package com.competra.data.services

import com.competra.data.database.entity.OrienteeringParticipants
import com.competra.data.database.entity.ParticipantGroups
import com.competra.data.database.entity.diary.Workouts
import com.competra.data.database.ioTransaction
import com.competra.domain.diary.WorkoutSource
import com.competra.tracking.TrackCodec
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsText
import io.ktor.http.isSuccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import org.slf4j.LoggerFactory

/** Сессия онлайн-трека из процесса трекинга (`GET /api/live-track/distances/{id}/tracks`). */
data class RaceTrackSession(
    @SerializedName("participantId") val participantId: String,
    @SerializedName("startedAt") val startedAt: Long,
    @SerializedName("trackEncoded") val trackEncoded: String?
)

/** Откуда брать онлайн-треки дистанции. Трекинг — отдельный процесс со своей БД, основной ходит к нему по HTTP. */
fun interface RaceTrackSource {
    suspend fun tracksOf(distanceId: Long): List<RaceTrackSession>
}

/** Треки по внутреннему адресу процесса трекинга ([baseUrl], например `http://tracking:8080`). */
class HttpRaceTrackSource(private val baseUrl: String) : RaceTrackSource {
    private val client = HttpClient(CIO) { install(HttpTimeout) { requestTimeoutMillis = 10_000 } }
    private val gson = Gson()

    private data class Envelope(@SerializedName("result") val result: List<RaceTrackSession>?)

    override suspend fun tracksOf(distanceId: Long): List<RaceTrackSession> {
        val response = client.get("${baseUrl.trimEnd('/')}/api/live-track/distances/$distanceId/tracks")
        if (!response.status.isSuccess()) return emptyList()
        return gson.fromJson(response.bodyAsText(), Envelope::class.java)?.result.orEmpty()
    }
}

/**
 * Подтягивает онлайн-трек участника (склеенные сессии live-track) в тренировку-старт, у которой своего трека
 * нет (раздел 5.2). Работает после коммита, в фоне: недоступный трекинг не мешает публиковать результаты.
 * Без [source] (переменная `TRACKING_INTERNAL_URL` не задана) ничего не делает.
 */
class RaceTrackAttacher(
    private val source: RaceTrackSource?,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
) {
    private val log = LoggerFactory.getLogger(RaceTrackAttacher::class.java)

    /** Запускает [attach] в фоне. */
    fun attachLater(workoutIds: List<Long>) {
        if (source == null || workoutIds.isEmpty()) return
        scope.launch {
            runCatching { attach(workoutIds) }.onFailure { log.warn("Race track attach failed: ${it.message}") }
        }
    }

    /** Тренировки-старты участников [participantIds] без трека — после привязки участника к аккаунту. */
    fun attachForParticipantsLater(participantIds: List<String>) {
        if (source == null || participantIds.isEmpty()) return
        scope.launch {
            runCatching {
                val ids = ioTransaction {
                    val linked = WorkoutLinks.workoutIdsFor(WorkoutSource.COMPETITION.name, participantIds)
                    if (linked.isEmpty()) emptyList()
                    else Workouts.select(Workouts.id)
                        .where { (Workouts.id inList linked) and Workouts.track.isNull() and (Workouts.isDeleted eq false) }
                        .map { it[Workouts.id] }
                }
                attach(ids)
            }.onFailure { log.warn("Race track attach failed: ${it.message}") }
        }
    }

    /** Записывает трек в тренировки [workoutIds], у которых его всё ещё нет. Возвращает число записанных. */
    suspend fun attach(workoutIds: List<Long>): Int {
        val trackSource = source ?: return 0
        val targets = ioTransaction {
            workoutIds.mapNotNull { id ->
                val workout = Workouts.selectAll().where { Workouts.id eq id }.singleOrNull() ?: return@mapNotNull null
                if (workout[Workouts.track] != null || workout[Workouts.isDeleted]) return@mapNotNull null
                val participantId = WorkoutLinks.externalIdOf(id, WorkoutSource.COMPETITION.name) ?: return@mapNotNull null
                val startedAt = workout[Workouts.startedAt] ?: return@mapNotNull null
                val participant = OrienteeringParticipants.selectAll()
                    .where { OrienteeringParticipants.id eq participantId }
                    .singleOrNull() ?: return@mapNotNull null
                val distanceId = ParticipantGroups.selectAll()
                    .where { ParticipantGroups.id eq participant[OrienteeringParticipants.groupId] }
                    .singleOrNull()?.get(ParticipantGroups.distanceId) ?: return@mapNotNull null
                Target(id, participantId, startedAt, distanceId)
            }
        }
        if (targets.isEmpty()) return 0
        val byDistance = targets.map { it.distanceId }.distinct().associateWith { trackSource.tracksOf(it) }
        var written = 0
        for (target in targets) {
            val encoded = mergedTrack(byDistance[target.distanceId].orEmpty().filter { it.participantId == target.participantId }, target.startedAt)
                ?: continue
            written += ioTransaction {
                Workouts.update({ (Workouts.id eq target.workoutId) and Workouts.track.isNull() }) {
                    it[track] = encoded
                    it[updatedAt] = System.currentTimeMillis()
                }
            }
        }
        return written
    }

    private data class Target(val workoutId: Long, val participantId: String, val startedAt: Long, val distanceId: Long)

    companion object {
        /** Склеивает сессии участника в один трек от начала тренировки; без точек — `null`. */
        fun mergedTrack(sessions: List<RaceTrackSession>, baseMs: Long): String? {
            val points = sessions
                .flatMap { TrackCodec.decode(it.startedAt, it.trackEncoded) }
                .sortedBy { it.t }
                .distinctBy { it.t }
            if (points.isEmpty()) return null
            return TrackCodec.encode(baseMs, points)
        }

        /** Источник по переменной окружения `TRACKING_INTERNAL_URL`; не задана — треки не подтягиваются. */
        fun fromEnv(): RaceTrackAttacher =
            RaceTrackAttacher(System.getenv("TRACKING_INTERNAL_URL")?.takeIf { it.isNotBlank() }?.let(::HttpRaceTrackSource))
    }
}
