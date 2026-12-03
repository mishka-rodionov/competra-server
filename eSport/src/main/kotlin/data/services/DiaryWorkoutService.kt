package com.competra.data.services

import com.competra.data.database.entity.diary.AzimuthLegResults
import com.competra.data.database.entity.diary.BikeDetails
import com.competra.data.database.entity.diary.PlannedSessions
import com.competra.data.database.entity.diary.RunDetails
import com.competra.data.database.entity.diary.SkiDetails
import com.competra.data.database.entity.diary.TrainingCourses
import com.competra.data.database.entity.diary.Workouts
import com.competra.data.database.entity.diary.WorkoutLaps
import com.competra.data.requests.diary.WorkoutLapDto
import com.competra.data.requests.diary.AzimuthLegResultDto
import com.competra.data.requests.diary.WorkoutRequest
import com.competra.data.requests.diary.WorkoutSourceLinkDto
import com.competra.data.response.diary.BikeDetailsResponse
import com.competra.data.response.diary.RunDetailsResponse
import com.competra.data.response.diary.SkiDetailsResponse
import com.competra.data.response.diary.WorkoutResponse
import com.competra.domain.diary.AzimuthTraining
import com.competra.domain.diary.HeartRateCodec
import com.competra.domain.diary.ManualZones
import com.competra.domain.diary.PlannedSessions as PlanRules
import com.competra.domain.diary.TrainingKind
import com.competra.domain.diary.RaceDiary
import com.competra.domain.diary.WorkoutSource
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.neq
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.batchInsert
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import com.competra.data.database.ioTransaction
import org.jetbrains.exposed.v1.jdbc.update

/**
 * Тренировочный дневник — независимый домен без конфликт-резолвинга (в отличие от
 * orienteering-сервисов): тренировки всегда однопользовательские, поэтому upsert всегда
 * перезаписывает запись владельца (last-write-wins), без сравнения updatedAt и без 409.
 *
 * Удаление мягкое (`is_deleted`, спека `training-plan.md`, раздел 7.3): надгробие отдаётся в
 * `GET ?includeDeleted=true`, по нему телефон убирает тренировку, удалённую в вебе. Удаление
 * побеждает: upsert удалённой тренировки её не восстанавливает.
 */
class DiaryWorkoutService {

    suspend fun upsertAll(userId: String, requests: List<WorkoutRequest>): List<WorkoutResponse> = dbQuery {
        val now = System.currentTimeMillis()
        requests.map { req -> upsertOne(userId, req, now) }
    }

    private fun upsertOne(userId: String, req: WorkoutRequest, now: Long): WorkoutResponse {
        val clientLinks = clientLinksOf(req)
        // Тренировка по workoutId, иначе — по уже известному внешнему id (Health Connect): та же запись с часов,
        // присланная повторно (переустановка приложения, потерянный ответ), не создаёт дубль.
        val existing = req.workoutId?.let { id ->
            Workouts.selectAll().where { (Workouts.id eq id) and (Workouts.userId eq userId) }.singleOrNull()
        } ?: clientLinks?.let { links ->
            WorkoutLinks.firstLinkedWorkoutId(userId, links)?.let { id ->
                Workouts.selectAll().where { (Workouts.id eq id) and (Workouts.userId eq userId) }.singleOrNull()
            }
        }

        // Удалённую не восстанавливаем — клиент получит надгробие и уберёт тренировку у себя. Так и тренировка с
        // часов, удалённая спортсменом, не возвращается повторным импортом (связь надгробия остаётся).
        if (existing != null && existing[Workouts.isDeleted]) return existing.toResponse()

        val heartRate = heartRateOf(req)
        val azimuth = azimuthOf(userId, req)
        val plannedSession = plannedSessionIdOf(userId, req.plannedSessionId)
        val type = PlanRules.workoutTypeOf(req.workoutType)?.name
        val rpeValue = PlanRules.rpeOf(req.rpe)
        val manualZones = ManualZones.toJson(req.manualZoneSeconds)
        // Тренировка-старт: источник и строку результата ведёт сервер — правка с клиента их не снимает.
        val isRace = existing?.get(Workouts.workoutSource) == WorkoutSource.COMPETITION.name
        val sourceValue = if (isRace) WorkoutSource.COMPETITION.name
            else RaceDiary.clientSourceOf(req.source)?.name ?: existing?.get(Workouts.workoutSource)
        val sourceAppValue = req.sourceApp?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_SOURCE_APP)
            ?: existing?.get(Workouts.sourceApp)
        val notesValue = existing?.get(Workouts.externalNote)?.takeIf { isRace }
            ?.let { line -> RaceDiary.notesWithResult(req.notes, line, line, MAX_NOTES) }
            ?: req.notes

        val workoutId = if (existing != null) {
            Workouts.update({ (Workouts.id eq existing[Workouts.id]) and (Workouts.userId eq userId) }) {
                it[sportType] = req.sportType
                it[status] = req.status
                it[scheduledDate] = req.scheduledDate
                it[startedAt] = req.startedAt
                it[durationSeconds] = req.durationSeconds
                it[distanceMeters] = req.distanceMeters
                it[elevationGainMeters] = req.elevationGainMeters
                it[notes] = notesValue
                it[workoutSource] = sourceValue
                it[sourceApp] = sourceAppValue
                it[track] = req.trackEncoded
                it[hrTrack] = heartRate.encoded
                it[avgHeartRate] = heartRate.avg
                it[maxHeartRate] = heartRate.max
                if (azimuth != null) {
                    it[trainingKind] = azimuth.kind.name
                    it[trainingCourseId] = azimuth.courseId
                    it[azimuthMode] = azimuth.mode
                    it[corridorHalfWidthMeters] = azimuth.corridorHalfWidth
                    it[medianGpsAccuracyMeters] = azimuth.medianAccuracy
                }
                it[plannedSessionId] = plannedSession
                it[workoutType] = type
                it[rpe] = rpeValue
                it[manualZoneSeconds] = manualZones
                it[updatedAt] = now
            }
            existing[Workouts.id]
        } else {
            Workouts.insert {
                it[Workouts.userId] = userId
                it[sportType] = req.sportType
                it[status] = req.status
                it[scheduledDate] = req.scheduledDate
                it[startedAt] = req.startedAt
                it[durationSeconds] = req.durationSeconds
                it[distanceMeters] = req.distanceMeters
                it[elevationGainMeters] = req.elevationGainMeters
                it[notes] = notesValue
                it[workoutSource] = sourceValue
                it[sourceApp] = sourceAppValue
                it[track] = req.trackEncoded
                it[hrTrack] = heartRate.encoded
                it[avgHeartRate] = heartRate.avg
                it[maxHeartRate] = heartRate.max
                if (azimuth != null) {
                    it[trainingKind] = azimuth.kind.name
                    it[trainingCourseId] = azimuth.courseId
                    it[azimuthMode] = azimuth.mode
                    it[corridorHalfWidthMeters] = azimuth.corridorHalfWidth
                    it[medianGpsAccuracyMeters] = azimuth.medianAccuracy
                }
                it[plannedSessionId] = plannedSession
                it[workoutType] = type
                it[rpe] = rpeValue
                it[manualZoneSeconds] = manualZones
                it[updatedAt] = now
            } get Workouts.id
        }

        if (plannedSession != null) movePlannedSessionLink(userId, plannedSession, workoutId, now)
        clientLinks?.let { links ->
            WorkoutLinks.replace(workoutId, userId, CLIENT_LINK_SOURCES, links, now)
            // Копия внешнего id основного источника — для клиентов, читающих `externalId`.
            if (sourceValue == WorkoutSource.HEALTH_CONNECT.name) {
                Workouts.update({ Workouts.id eq workoutId }) {
                    it[externalId] = links.firstOrNull { link -> link.source == sourceValue }?.externalId
                }
            }
        }
        upsertDetails(workoutId, req)
        // Клиент без полей азимута (веб-редактор, старые версии приложения) их не трогает.
        if (azimuth != null && req.azimuthLegs != null) {
            upsertAzimuthLegs(workoutId, if (azimuth.kind == TrainingKind.AZIMUTH) req.azimuthLegs else emptyList())
        } else if (azimuth?.kind == TrainingKind.REGULAR) {
            upsertAzimuthLegs(workoutId, emptyList())
        }
        // Круги: список заменяет сохранённые целиком, поля нет (веб-редактор, старые версии) — не трогаем.
        req.laps?.let { upsertLaps(workoutId, it) }

        return Workouts.selectAll().where { Workouts.id eq workoutId }.single().toResponse()
    }

    /**
     * Связи Health Connect из запроса без повторов, пустых и слишком длинных id; `null` — поля нет (не трогать).
     * Связи источников, которые ведёт сервер (тренировка-старт, облака), клиент прислать не может.
     */
    private fun clientLinksOf(req: WorkoutRequest): List<SourceLink>? = req.sourceLinks?.mapNotNull { dto ->
        val source = RaceDiary.clientLinkSourceOf(dto.source) ?: return@mapNotNull null
        val id = dto.externalId.trim().takeIf { it.isNotEmpty() && it.length <= WorkoutLinks.MAX_EXTERNAL_ID } ?: return@mapNotNull null
        SourceLink(source.name, id)
    }?.distinct()

    /**
     * Плановая для привязки: только своя и не удалённая, иначе `null` (ссылка не сохраняется).
     */
    private fun plannedSessionIdOf(userId: String, id: Long?): Long? = id?.takeIf {
        !PlannedSessions.selectAll()
            .where { (PlannedSessions.id eq it) and (PlannedSessions.userId eq userId) and (PlannedSessions.isDeleted eq false) }
            .empty()
    }

    /** Одна плановая — не больше одной тренировки: повторная привязка переносит ссылку. */
    private fun movePlannedSessionLink(userId: String, plannedSessionId: Long, workoutId: Long, now: Long) {
        Workouts.update({
            (Workouts.userId eq userId) and (Workouts.plannedSessionId eq plannedSessionId) and (Workouts.id neq workoutId)
        }) {
            it[Workouts.plannedSessionId] = null
            it[updatedAt] = now
        }
    }

    private data class StoredHeartRate(val encoded: String?, val avg: Int?, val max: Int?)

    /**
     * Пульс к сохранению. Агрегаты пересчитываются по самой строке пульса, когда она есть: клиент
     * мог прислать их пустыми или неправдоподобными. Без строки — агрегаты как прислал клиент, если
     * они в допустимом диапазоне (ручной ввод в будущем).
     */
    private fun heartRateOf(req: WorkoutRequest): StoredHeartRate {
        val encoded = req.heartRateEncoded?.takeIf { it.isNotBlank() }
        if (encoded != null) {
            val aggregates = HeartRateCodec.aggregates(HeartRateCodec.decode(req.startedAt ?: 0L, encoded))
            if (aggregates != null) return StoredHeartRate(encoded, aggregates.avgBpm, aggregates.maxBpm)
        }
        val valid = HeartRateCodec.MIN_VALID_BPM..HeartRateCodec.MAX_VALID_BPM
        return StoredHeartRate(
            encoded = null,
            avg = req.avgHeartRate?.takeIf { it in valid },
            max = req.maxHeartRate?.takeIf { it in valid }
        )
    }

    private data class StoredAzimuth(
        val kind: TrainingKind,
        val courseId: Long?,
        val mode: String?,
        val corridorHalfWidth: Int?,
        val medianAccuracy: Double?
    )

    /**
     * Поля азимутной тренировки. Дистанция принимается, только если она принадлежит тому же
     * пользователю — иначе ссылка сохраняется пустой. У обычной тренировки поля азимута пусты.
     * `null` — клиент не прислал `trainingKind` (веб-редактор, версии приложения до тренировки
     * азимута): сохранённые поля азимута и итоги перегонов не трогаем, иначе правка их сотрёт.
     */
    private fun azimuthOf(userId: String, req: WorkoutRequest): StoredAzimuth? {
        if (req.trainingKind == null) return null
        val kind = AzimuthTraining.trainingKindOf(req.trainingKind)
        if (kind != TrainingKind.AZIMUTH) return StoredAzimuth(kind, null, null, null, AzimuthTraining.medianAccuracyOf(req.medianGpsAccuracyMeters))
        val courseId = req.trainingCourseId?.takeIf { id ->
            !TrainingCourses.selectAll()
                .where { (TrainingCourses.id eq id) and (TrainingCourses.userId eq userId) }
                .empty()
        }
        return StoredAzimuth(
            kind = kind,
            courseId = courseId,
            mode = AzimuthTraining.azimuthModeOf(req.azimuthMode)?.name,
            corridorHalfWidth = AzimuthTraining.corridorHalfWidthOf(req.corridorHalfWidthMeters),
            medianAccuracy = AzimuthTraining.medianAccuracyOf(req.medianGpsAccuracyMeters)
        )
    }

    /** Итоги перегонов заменяются целиком: телефон всегда присылает полный список. */
    private fun upsertAzimuthLegs(workoutId: Long, legs: List<AzimuthLegResultDto>) {
        @Suppress("DEPRECATION")
        AzimuthLegResults.deleteWhere { AzimuthLegResults.workoutId eq workoutId }
        val unique = legs.filter { it.legIndex >= 0 }.distinctBy { it.legIndex }.sortedBy { it.legIndex }
        if (unique.isEmpty()) return
        AzimuthLegResults.batchInsert(unique) { leg ->
            this[AzimuthLegResults.workoutId] = workoutId
            this[AzimuthLegResults.legIndex] = leg.legIndex
            this[AzimuthLegResults.fromLabel] = leg.fromLabel.take(AzimuthTraining.MAX_LABEL_LENGTH)
            this[AzimuthLegResults.toLabel] = leg.toLabel.take(AzimuthTraining.MAX_LABEL_LENGTH)
            this[AzimuthLegResults.lengthMeters] = leg.lengthMeters.coerceAtLeast(0)
            this[AzimuthLegResults.durationSeconds] = leg.durationSeconds
            this[AzimuthLegResults.maxDeviationMeters] = leg.maxDeviationMeters
            this[AzimuthLegResults.meanDeviationMeters] = leg.meanDeviationMeters
            this[AzimuthLegResults.rmsDeviationMeters] = leg.rmsDeviationMeters
            this[AzimuthLegResults.finishMissMeters] = leg.finishMissMeters
            this[AzimuthLegResults.angularErrorDeg] = leg.angularErrorDeg?.takeIf { it.isFinite() }
            this[AzimuthLegResults.outOfCorridorSeconds] = leg.outOfCorridorSeconds
            this[AzimuthLegResults.searchSeconds] = leg.searchSeconds
            this[AzimuthLegResults.isSkipped] = leg.isSkipped
            this[AzimuthLegResults.hasPoorGps] = leg.hasPoorGps
            this[AzimuthLegResults.startOffsetSeconds] = leg.startOffsetSeconds
            this[AzimuthLegResults.endOffsetSeconds] = leg.endOffsetSeconds
        }
    }

    /** Круги заменяются целиком; номер круга уникален, отрицательный — отбрасывается, доля в цели — 0–100. */
    private fun upsertLaps(workoutId: Long, laps: List<WorkoutLapDto>) {
        @Suppress("DEPRECATION")
        WorkoutLaps.deleteWhere { WorkoutLaps.workoutId eq workoutId }
        val unique = laps.filter { it.lapIndex >= 0 && it.endOffsetSeconds >= it.startOffsetSeconds }
            .distinctBy { it.lapIndex }
            .sortedBy { it.lapIndex }
            .take(MAX_LAPS)
        if (unique.isEmpty()) return
        WorkoutLaps.batchInsert(unique) { lap ->
            this[WorkoutLaps.workoutId] = workoutId
            this[WorkoutLaps.lapIndex] = lap.lapIndex
            this[WorkoutLaps.stepIndex] = lap.stepIndex?.takeIf { it >= 0 }
            this[WorkoutLaps.startOffsetSeconds] = lap.startOffsetSeconds
            this[WorkoutLaps.endOffsetSeconds] = lap.endOffsetSeconds
            this[WorkoutLaps.distanceMeters] = lap.distanceMeters?.takeIf { it >= 0 }
            this[WorkoutLaps.avgHeartRate] = lap.avgHeartRate?.takeIf { it in HeartRateCodec.MIN_VALID_BPM..HeartRateCodec.MAX_VALID_BPM }
            this[WorkoutLaps.avgPaceSecPerKm] = lap.avgPaceSecPerKm?.takeIf { it > 0 }
            this[WorkoutLaps.targetShare] = lap.targetShare?.coerceIn(0, 100)
            this[WorkoutLaps.isManual] = lap.isManual
        }
    }

    private fun upsertDetails(workoutId: Long, req: WorkoutRequest) {
        @Suppress("DEPRECATION")
        RunDetails.deleteWhere { RunDetails.workoutId eq workoutId }
        @Suppress("DEPRECATION")
        BikeDetails.deleteWhere { BikeDetails.workoutId eq workoutId }
        @Suppress("DEPRECATION")
        SkiDetails.deleteWhere { SkiDetails.workoutId eq workoutId }

        req.runDetails?.let { details ->
            RunDetails.insert {
                it[RunDetails.workoutId] = workoutId
                it[cadenceSpm] = details.cadenceSpm
            }
        }
        req.bikeDetails?.let { details ->
            BikeDetails.insert {
                it[BikeDetails.workoutId] = workoutId
                it[cadenceRpm] = details.cadenceRpm
                it[powerWatts] = details.powerWatts
            }
        }
        req.skiDetails?.let { details ->
            SkiDetails.insert {
                it[SkiDetails.workoutId] = workoutId
                it[style] = details.style
            }
        }
    }

    /**
     * Тренировки пользователя. [includeDeleted] — с надгробиями удалённых (`isDeleted: true`): их просит
     * синк телефона; веб и версии приложения до плана тренировок получают только живые.
     */
    suspend fun getByUser(userId: String, includeDeleted: Boolean = false): List<WorkoutResponse> = dbQuery {
        Workouts.selectAll()
            .where {
                if (includeDeleted) Workouts.userId eq userId
                else (Workouts.userId eq userId) and (Workouts.isDeleted eq false)
            }
            .map { it.toResponse() }
    }

    /**
     * Мягко удаляет тренировку владельца: строка остаётся надгробием для синка, а трек, пульс, заметка и
     * привязка к плану стираются (плановая снова становится «Впереди» / «Пропущена»).
     */
    suspend fun deleteById(id: Long, userId: String): Boolean = dbQuery {
        Workouts.update({ (Workouts.id eq id) and (Workouts.userId eq userId) }) {
            it[isDeleted] = true
            it[plannedSessionId] = null
            it[track] = null
            it[hrTrack] = null
            it[notes] = null
            it[updatedAt] = System.currentTimeMillis()
        }.also { updated ->
            // Круги — измерения, как трек и пульс: у надгробия их нет.
            @Suppress("DEPRECATION")
            if (updated > 0) WorkoutLaps.deleteWhere { WorkoutLaps.workoutId eq id }
        } > 0
    }

    private fun ResultRow.toResponse(): WorkoutResponse {
        val workoutId = this[Workouts.id]
        val run = RunDetails.selectAll().where { RunDetails.workoutId eq workoutId }.singleOrNull()
        val bike = BikeDetails.selectAll().where { BikeDetails.workoutId eq workoutId }.singleOrNull()
        val ski = SkiDetails.selectAll().where { SkiDetails.workoutId eq workoutId }.singleOrNull()
        val legs = AzimuthLegResults.selectAll()
            .where { AzimuthLegResults.workoutId eq workoutId }
            .orderBy(AzimuthLegResults.legIndex)
            .map { it.toLegDto() }
        val laps = WorkoutLaps.selectAll()
            .where { WorkoutLaps.workoutId eq workoutId }
            .orderBy(WorkoutLaps.lapIndex)
            .map { it.toLapDto() }

        return WorkoutResponse(
            id = workoutId,
            sportType = this[Workouts.sportType],
            status = this[Workouts.status],
            scheduledDate = this[Workouts.scheduledDate],
            startedAt = this[Workouts.startedAt],
            durationSeconds = this[Workouts.durationSeconds],
            distanceMeters = this[Workouts.distanceMeters],
            elevationGainMeters = this[Workouts.elevationGainMeters],
            notes = this[Workouts.notes],
            trackEncoded = this[Workouts.track],
            heartRateEncoded = this[Workouts.hrTrack],
            avgHeartRate = this[Workouts.avgHeartRate],
            maxHeartRate = this[Workouts.maxHeartRate],
            trainingKind = this[Workouts.trainingKind],
            trainingCourseId = this[Workouts.trainingCourseId],
            azimuthMode = this[Workouts.azimuthMode],
            corridorHalfWidthMeters = this[Workouts.corridorHalfWidthMeters],
            medianGpsAccuracyMeters = this[Workouts.medianGpsAccuracyMeters],
            azimuthLegs = legs,
            plannedSessionId = this[Workouts.plannedSessionId],
            workoutType = this[Workouts.workoutType],
            rpe = this[Workouts.rpe],
            source = this[Workouts.workoutSource],
            externalId = this[Workouts.externalId],
            sourceApp = this[Workouts.sourceApp],
            sourceLinks = WorkoutLinks.linksOf(listOf(workoutId))[workoutId].orEmpty()
                .map { WorkoutSourceLinkDto(source = it.source, externalId = it.externalId) },
            sourceCompetitionId = this[Workouts.sourceCompetitionId],
            manualZoneSeconds = ManualZones.fromJson(this[Workouts.manualZoneSeconds]),
            laps = laps,
            isDeleted = this[Workouts.isDeleted],
            runDetails = run?.let { RunDetailsResponse(cadenceSpm = it[RunDetails.cadenceSpm]) },
            bikeDetails = bike?.let {
                BikeDetailsResponse(cadenceRpm = it[BikeDetails.cadenceRpm], powerWatts = it[BikeDetails.powerWatts])
            },
            skiDetails = ski?.let { SkiDetailsResponse(style = it[SkiDetails.style]) },
            updatedAt = this[Workouts.updatedAt]
        )
    }

    private fun ResultRow.toLapDto(): WorkoutLapDto = WorkoutLapDto(
        lapIndex = this[WorkoutLaps.lapIndex],
        stepIndex = this[WorkoutLaps.stepIndex],
        startOffsetSeconds = this[WorkoutLaps.startOffsetSeconds],
        endOffsetSeconds = this[WorkoutLaps.endOffsetSeconds],
        distanceMeters = this[WorkoutLaps.distanceMeters],
        avgHeartRate = this[WorkoutLaps.avgHeartRate],
        avgPaceSecPerKm = this[WorkoutLaps.avgPaceSecPerKm],
        targetShare = this[WorkoutLaps.targetShare],
        isManual = this[WorkoutLaps.isManual]
    )

    private fun ResultRow.toLegDto(): AzimuthLegResultDto = AzimuthLegResultDto(
        legIndex = this[AzimuthLegResults.legIndex],
        fromLabel = this[AzimuthLegResults.fromLabel],
        toLabel = this[AzimuthLegResults.toLabel],
        lengthMeters = this[AzimuthLegResults.lengthMeters],
        durationSeconds = this[AzimuthLegResults.durationSeconds],
        maxDeviationMeters = this[AzimuthLegResults.maxDeviationMeters],
        meanDeviationMeters = this[AzimuthLegResults.meanDeviationMeters],
        rmsDeviationMeters = this[AzimuthLegResults.rmsDeviationMeters],
        finishMissMeters = this[AzimuthLegResults.finishMissMeters],
        angularErrorDeg = this[AzimuthLegResults.angularErrorDeg],
        outOfCorridorSeconds = this[AzimuthLegResults.outOfCorridorSeconds],
        searchSeconds = this[AzimuthLegResults.searchSeconds],
        isSkipped = this[AzimuthLegResults.isSkipped],
        hasPoorGps = this[AzimuthLegResults.hasPoorGps],
        startOffsetSeconds = this[AzimuthLegResults.startOffsetSeconds],
        endOffsetSeconds = this[AzimuthLegResults.endOffsetSeconds]
    )

    private suspend fun <T> dbQuery(block: suspend () -> T): T =
        ioTransaction { block() }

    private companion object {
        /** Длина колонки `workouts.notes`. */
        const val MAX_NOTES = 1000

        /** Больше кругов не сохраняется (ультра с автокругом по 200 м — около тысячи). */
        const val MAX_LAPS = 2000

        /** Длина колонки `workouts.source_app`. */
        const val MAX_SOURCE_APP = 100

        /** Источники связей, которые присылает клиент (`sourceLinks`). */
        val CLIENT_LINK_SOURCES = setOf(WorkoutSource.HEALTH_CONNECT.name)
    }
}
