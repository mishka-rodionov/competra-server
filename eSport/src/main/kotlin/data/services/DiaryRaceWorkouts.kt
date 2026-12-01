package com.competra.data.services

import com.competra.data.database.entity.Competitions
import com.competra.data.database.entity.OrienteeringCompetitions
import com.competra.data.database.entity.OrienteeringParticipants
import com.competra.data.database.entity.OrienteeringResults
import com.competra.data.database.entity.diary.PlannedSessions
import com.competra.data.database.entity.diary.WorkoutSourceLinks
import com.competra.data.database.entity.diary.Workouts
import com.competra.domain.diary.RaceDiary
import com.competra.domain.diary.WorkoutSource
import com.competra.domain.diary.WorkoutType
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.core.isNotNull
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.core.lessEq
import org.jetbrains.exposed.v1.core.neq
import org.jetbrains.exposed.v1.core.or
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import kotlin.math.abs

/**
 * Тренировки-старты из результатов соревнования (спека `training-plan-stages-3-4.md`, раздел 5.2). Сервер
 * сам создаёт выполненную тренировку `ORIENTEERING` / `RACE` у каждого участника с аккаунтом при публикации
 * результатов и обновляет её при исправлениях.
 *
 * - Задним числом не создаёт: только у соревнований с [Competitions.raceWorkoutsSince] (результаты
 *   опубликованы после выхода фичи) и пока результаты опубликованы.
 * - Не дублирует: тренировку телефона, пересекающуюся со стартом, дополняет результатом.
 * - Удалённую спортсменом (надгробие: связь `COMPETITION` → id участника в [WorkoutSourceLinks] остаётся) не
 *   восстанавливает, DNS тренировку не получает.
 * - Повторная синхронизация меняет только результатные поля: RPE, тип, привязку и текст спортсмена не трогает.
 *
 * Функции вызываются внутри открытой транзакции и возвращают id тренировок без трека — им
 * [RaceTrackAttacher] подтянет онлайн-трек после коммита.
 */
internal object DiaryRaceWorkouts {

    private val PUBLISHED = listOf("PRELIMINARY", "OFFICIAL")
    private const val SPORT_ORIENTEERING = "ORIENTEERING"
    private const val STATUS_COMPLETED = "COMPLETED"

    /** Ставит метку «тренировки-старты включены» при первой публикации результатов. */
    fun enable(competitionId: String, now: Long) {
        Competitions.update({ (Competitions.id eq competitionId) and Competitions.raceWorkoutsSince.isNull() }) {
            it[raceWorkoutsSince] = now
        }
    }

    /** Тренировки-старты по соревнованию сейчас создаются и обновляются. */
    fun isEnabled(competitionId: String): Boolean {
        val comp = Competitions.selectAll().where { Competitions.id eq competitionId }.singleOrNull() ?: return false
        return comp[Competitions.raceWorkoutsSince] != null && comp[Competitions.resultsStatus] in PUBLISHED
    }

    /** Все участники соревнования с аккаунтом — при публикации результатов. */
    fun syncCompetition(competitionId: String, now: Long): List<Long> {
        if (!isEnabled(competitionId)) return emptyList()
        return OrienteeringParticipants.selectAll()
            .where { (OrienteeringParticipants.competitionId eq competitionId) and OrienteeringParticipants.userId.isNotNull() }
            .mapNotNull { syncParticipantRow(it, now) }
    }

    /**
     * Участники с аккаунтом в группах сохранённых результатов: смена одного результата сдвигает места и
     * отставание всей группы.
     */
    fun syncGroups(competitionId: String, groupIds: Collection<Long>, now: Long): List<Long> {
        if (groupIds.isEmpty() || !isEnabled(competitionId)) return emptyList()
        val participantIds = OrienteeringResults.select(OrienteeringResults.participantId)
            .where { (OrienteeringResults.competitionId eq competitionId) and (OrienteeringResults.groupId inList groupIds) }
            .map { it[OrienteeringResults.participantId] }
            .toSet()
        return OrienteeringParticipants.selectAll()
            .where {
                (OrienteeringParticipants.competitionId eq competitionId) and OrienteeringParticipants.userId.isNotNull() and
                    ((OrienteeringParticipants.groupId inList groupIds) or (OrienteeringParticipants.id inList participantIds))
            }
            .mapNotNull { syncParticipantRow(it, now) }
    }

    /** Один участник — после привязки к аккаунту. */
    fun syncParticipant(participantId: String, now: Long): List<Long> {
        val participant = OrienteeringParticipants.selectAll()
            .where { OrienteeringParticipants.id eq participantId }
            .singleOrNull() ?: return emptyList()
        if (!isEnabled(participant[OrienteeringParticipants.competitionId])) return emptyList()
        return listOfNotNull(syncParticipantRow(participant, now))
    }

    /** @return id тренировки, которой нужен онлайн-трек (своего трека нет), иначе `null`. */
    private fun syncParticipantRow(participant: ResultRow, now: Long): Long? {
        val userId = participant[OrienteeringParticipants.userId]?.takeIf { it.isNotBlank() } ?: return null
        val participantId = participant[OrienteeringParticipants.id]
        val competitionId = participant[OrienteeringParticipants.competitionId]
        val comp = Competitions.selectAll().where { Competitions.id eq competitionId }.single()
        val orient = OrienteeringCompetitions.selectAll().where { OrienteeringCompetitions.id eq competitionId }.singleOrNull()
        val entry = RaceResults.entryOf(participant)
        val existing = WorkoutLinks.linkedWorkoutId(userId, WorkoutSource.COMPETITION.name, participantId)
            ?.let { id -> Workouts.selectAll().where { Workouts.id eq id }.singleOrNull() }
        // Удалённую спортсменом не восстанавливаем.
        if (existing != null && existing[Workouts.isDeleted]) return null
        if (existing == null && !RaceDiary.earnsWorkout(entry.summary.status)) return null

        val line = RaceDiary.resultLine(entry.summary)
        val competitionStart = orient?.get(OrienteeringCompetitions.startTime) ?: comp[Competitions.startDate]
        val startMs = RaceDiary.raceStartMs(
            resultStart = entry.result?.get(OrienteeringResults.startTime),
            protocolStart = participant[OrienteeringParticipants.startTime],
            competitionStart = competitionStart
        )
        val duration = RaceDiary.raceDurationSeconds(
            totalTimeSeconds = entry.result?.get(OrienteeringResults.totalTime),
            startMs = startMs,
            readAtMs = entry.result?.get(OrienteeringResults.readAt)
        )

        if (existing != null) {
            Workouts.update({ Workouts.id eq existing[Workouts.id] }) {
                it[notes] = RaceDiary.notesWithResult(existing[Workouts.notes], existing[Workouts.externalNote], line, MAX_NOTES)
                it[externalNote] = line
                if (existing[Workouts.isAutoCreated]) {
                    it[startedAt] = startMs
                    it[durationSeconds] = duration
                    it[distanceMeters] = entry.distanceMeters
                    it[elevationGainMeters] = entry.climbMeters
                }
                it[updatedAt] = now
            }
            return existing[Workouts.id].takeIf { existing[Workouts.track] == null }
        }

        val zone = RaceDiary.zoneOf(comp[Competitions.timeZoneId])
        val plan = racePlanFor(userId, competitionId, RaceDiary.dayOf(startMs, zone).toString())
        val candidate = mergeCandidate(userId, startMs, duration)
        if (candidate != null) {
            val planId = candidate[Workouts.plannedSessionId] ?: plan
            Workouts.update({ Workouts.id eq candidate[Workouts.id] }) {
                it[workoutSource] = WorkoutSource.COMPETITION.name
                it[externalId] = participantId
                it[sourceCompetitionId] = competitionId
                it[notes] = RaceDiary.notesWithResult(candidate[Workouts.notes], null, line, MAX_NOTES)
                it[externalNote] = line
                it[workoutType] = candidate[Workouts.workoutType] ?: WorkoutType.RACE.name
                it[plannedSessionId] = planId
                it[updatedAt] = now
            }
            // Связи тренировки (например, Health Connect у тренировки с часов) остаются, добавляется связь старта.
            WorkoutLinks.attach(candidate[Workouts.id], userId, WorkoutSource.COMPETITION.name, participantId, now)
            if (planId != null) moveLink(userId, planId, candidate[Workouts.id], now)
            return candidate[Workouts.id].takeIf { candidate[Workouts.track] == null }
        }

        val workoutId = Workouts.insert {
            it[Workouts.userId] = userId
            it[sportType] = SPORT_ORIENTEERING
            it[status] = STATUS_COMPLETED
            it[startedAt] = startMs
            it[durationSeconds] = duration
            it[distanceMeters] = entry.distanceMeters
            it[elevationGainMeters] = entry.climbMeters
            it[notes] = line.take(MAX_NOTES)
            it[workoutType] = WorkoutType.RACE.name
            it[plannedSessionId] = plan
            it[workoutSource] = WorkoutSource.COMPETITION.name
            it[externalId] = participantId
            it[sourceCompetitionId] = competitionId
            it[externalNote] = line
            it[isAutoCreated] = true
            it[updatedAt] = now
        } get Workouts.id
        WorkoutLinks.attach(workoutId, userId, WorkoutSource.COMPETITION.name, participantId, now)
        if (plan != null) moveLink(userId, plan, workoutId, now)
        return workoutId
    }

    /**
     * Плановая `RACE` соревнования на день старта (иначе — первого дня), не удалённая и ещё ни к чему не
     * привязанная: чужую привязку спортсмена не перехватываем.
     */
    private fun racePlanFor(userId: String, competitionId: String, day: String): Long? {
        val plans = PlannedSessions.selectAll()
            .where {
                (PlannedSessions.userId eq userId) and (PlannedSessions.sourceCompetitionId eq competitionId) and
                    (PlannedSessions.isDeleted eq false)
            }
            .orderBy(PlannedSessions.sourceDay to SortOrder.ASC)
            .toList()
        val plan = plans.firstOrNull { it[PlannedSessions.plannedDate] == day } ?: plans.firstOrNull() ?: return null
        val planId = plan[PlannedSessions.id]
        val taken = !Workouts.selectAll()
            .where { (Workouts.plannedSessionId eq planId) and (Workouts.isDeleted eq false) }
            .empty()
        return planId.takeIf { !taken }
    }

    /**
     * Выполненная тренировка ориентирования пользователя, пересекающаяся со стартом, — ближайшая по времени начала.
     * Уже ставшая стартом (есть связь `COMPETITION`) не подходит; тренировка с часов (связь Health Connect) — подходит.
     */
    private fun mergeCandidate(userId: String, startMs: Long, duration: Int?): ResultRow? {
        val rows = Workouts.selectAll()
            .where {
                (Workouts.userId eq userId) and (Workouts.sportType eq SPORT_ORIENTEERING) and
                    (Workouts.status eq STATUS_COMPLETED) and (Workouts.isDeleted eq false) and
                    Workouts.startedAt.isNotNull() and
                    (Workouts.startedAt greaterEq (startMs - DAY_MS)) and (Workouts.startedAt lessEq (startMs + DAY_MS))
            }
            .filter { row ->
                RaceDiary.overlapsRace(row[Workouts.startedAt]!!, row[Workouts.durationSeconds], startMs, duration)
            }
        if (rows.isEmpty()) return null
        val races = WorkoutSourceLinks.select(WorkoutSourceLinks.workoutId)
            .where {
                (WorkoutSourceLinks.workoutId inList rows.map { it[Workouts.id] }) and
                    (WorkoutSourceLinks.linkSource eq WorkoutSource.COMPETITION.name)
            }
            .map { it[WorkoutSourceLinks.workoutId] }
            .toSet()
        return rows.filter { it[Workouts.id] !in races && it[Workouts.workoutSource] != WorkoutSource.COMPETITION.name }
            .minByOrNull { abs(it[Workouts.startedAt]!! - startMs) }
    }

    private fun moveLink(userId: String, planId: Long, workoutId: Long, now: Long) {
        Workouts.update({ (Workouts.userId eq userId) and (Workouts.plannedSessionId eq planId) and (Workouts.id neq workoutId) }) {
            it[plannedSessionId] = null
            it[updatedAt] = now
        }
    }

    /** Длина колонки `workouts.notes`. */
    private const val MAX_NOTES = 1000
    private const val DAY_MS = 24 * 3600 * 1000L
}
