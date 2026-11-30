package com.competra.data.services

import com.competra.data.database.entity.diary.PlannedSessions
import com.competra.data.database.entity.diary.TrainingCourses
import com.competra.data.database.entity.diary.Workouts
import com.competra.data.database.ioTransaction
import com.competra.data.requests.diary.PlannedSessionRequest
import com.competra.data.response.diary.PlannedSessionResponse
import com.competra.domain.diary.AzimuthTraining
import com.competra.domain.diary.RaceDiary
import com.competra.domain.diary.WorkoutType
import com.competra.domain.diary.PlannedSessions as PlanRules
import io.ktor.server.plugins.BadRequestException
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.lessEq
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update

/**
 * Плановые тренировки дневника (спека `training-plan.md`, этап 2). Как тренировки — без
 * конфликт-резолвинга (last-write-wins): план пока правит только сам спортсмен; 409 появится вместе с
 * тренером. Удаление мягкое и побеждает: правка удалённой плановой её не восстанавливает.
 */
class PlannedSessionService {

    /** Сохраняет плановые пользователя; ответ — в том же порядке, что и [requests]. Неверная дата — 400. */
    suspend fun upsertAll(userId: String, requests: List<PlannedSessionRequest>): List<PlannedSessionResponse> =
        ioTransaction {
            val now = System.currentTimeMillis()
            requests.map { upsertOne(userId, it, now) }
        }

    private fun upsertOne(userId: String, req: PlannedSessionRequest, now: Long): PlannedSessionResponse {
        val plannedDate = PlanRules.plannedDateOf(req.plannedDate)
            ?: throw BadRequestException("plannedDate должна быть днём в формате YYYY-MM-DD")
        val sportType = req.sportType?.trim()?.takeIf { it.isNotEmpty() }?.take(20)
            ?: throw BadRequestException("sportType is required")
        val intensity = PlanRules.targetIntensityOf(req.targetIntensityType, req.targetIntensityValue)
        val courseId = req.trainingCourseId?.takeIf { id ->
            !TrainingCourses.selectAll()
                .where { (TrainingCourses.id eq id) and (TrainingCourses.userId eq userId) }
                .empty()
        }

        val existing = req.plannedSessionId?.let { id ->
            PlannedSessions.selectAll()
                .where { (PlannedSessions.id eq id) and (PlannedSessions.userId eq userId) }
                .singleOrNull()
        }
        // Удалённую плановую не восстанавливаем — клиент получит надгробие и уберёт её у себя.
        if (existing != null && existing[PlannedSessions.isDeleted]) return existing.toPlannedSessionResponse()

        // Старт из Competra: дата и вид спорта — от соревнования, тип остаётся «Старт» (раздел 5.1).
        val fromCompetition = existing?.get(PlannedSessions.sourceCompetitionId) != null
        val workoutTypeValue = if (fromCompetition) WorkoutType.RACE else PlanRules.plannedWorkoutTypeOf(req.workoutType)
        val priority = RaceDiary.racePriorityOf(req.racePriority)?.name?.takeIf { workoutTypeValue == WorkoutType.RACE }
        val skip = PlanRules.skipReasonOf(req.skipReason)
        val skipNoteValue = PlanRules.skipNoteOf(skip, req.skipNote)

        val id = if (existing != null) {
            PlannedSessions.update({ PlannedSessions.id eq existing[PlannedSessions.id] }) {
                if (!fromCompetition) {
                    it[PlannedSessions.plannedDate] = plannedDate
                    it[PlannedSessions.sportType] = sportType
                }
                it[workoutType] = workoutTypeValue.name
                it[racePriority] = priority
                it[skipReason] = skip?.name
                it[skipNote] = skipNoteValue
                it[trainingKind] = AzimuthTraining.trainingKindOf(req.trainingKind).name
                it[title] = PlanRules.titleOf(req.title)
                it[description] = PlanRules.descriptionOf(req.description)
                it[targetDurationSeconds] = PlanRules.targetDurationOf(req.targetDurationSeconds)
                it[targetDistanceMeters] = PlanRules.targetDistanceOf(req.targetDistanceMeters)
                it[targetIntensityType] = intensity?.type?.name
                it[targetIntensityValue] = intensity?.value
                it[trainingCourseId] = courseId
                it[sortOrder] = req.sortOrder ?: 0
                it[updatedAt] = now
            }
            existing[PlannedSessions.id]
        } else {
            PlannedSessions.insert {
                it[PlannedSessions.userId] = userId
                it[authorUserId] = userId
                it[PlannedSessions.plannedDate] = plannedDate
                it[PlannedSessions.sportType] = sportType
                it[workoutType] = workoutTypeValue.name
                it[racePriority] = priority
                it[skipReason] = skip?.name
                it[skipNote] = skipNoteValue
                it[trainingKind] = AzimuthTraining.trainingKindOf(req.trainingKind).name
                it[title] = PlanRules.titleOf(req.title)
                it[description] = PlanRules.descriptionOf(req.description)
                it[targetDurationSeconds] = PlanRules.targetDurationOf(req.targetDurationSeconds)
                it[targetDistanceMeters] = PlanRules.targetDistanceOf(req.targetDistanceMeters)
                it[targetIntensityType] = intensity?.type?.name
                it[targetIntensityValue] = intensity?.value
                it[trainingCourseId] = courseId
                it[sortOrder] = req.sortOrder ?: 0
                it[updatedAt] = now
            } get PlannedSessions.id
        }
        return PlannedSessions.selectAll().where { PlannedSessions.id eq id }.single().toPlannedSessionResponse()
    }

    /**
     * Плановые владельца, **включая удалённые** — по ним клиенты синхронизируют удаление. [from] и [to] —
     * необязательные границы `YYYY-MM-DD` включительно (строки этого формата сравниваются как даты).
     */
    suspend fun getByUser(userId: String, from: String?, to: String?): List<PlannedSessionResponse> = ioTransaction {
        PlannedSessions.selectAll()
            .where {
                var condition = PlannedSessions.userId eq userId
                if (from != null) condition = condition and (PlannedSessions.plannedDate greaterEq from)
                if (to != null) condition = condition and (PlannedSessions.plannedDate lessEq to)
                condition
            }
            .orderBy(PlannedSessions.plannedDate to SortOrder.ASC, PlannedSessions.sortOrder to SortOrder.ASC)
            .map { it.toPlannedSessionResponse() }
    }

    /**
     * Мягко удаляет плановую владельца. Привязанные тренировки остаются, ссылка на план у них обнуляется
     * (и `updated_at` сдвигается — клиенты увидят это при следующем pull).
     */
    suspend fun markDeleted(id: Long, userId: String): Boolean = ioTransaction {
        val now = System.currentTimeMillis()
        val updated = PlannedSessions.update({ (PlannedSessions.id eq id) and (PlannedSessions.userId eq userId) }) {
            it[isDeleted] = true
            it[updatedAt] = now
        }
        if (updated > 0) {
            Workouts.update({ (Workouts.plannedSessionId eq id) and (Workouts.userId eq userId) }) {
                it[plannedSessionId] = null
                it[updatedAt] = now
            }
        }
        updated > 0
    }
}

/** Строка `planned_sessions` → ответ API. */
internal fun ResultRow.toPlannedSessionResponse(): PlannedSessionResponse = PlannedSessionResponse(
    id = this[PlannedSessions.id],
    plannedDate = this[PlannedSessions.plannedDate],
    sportType = this[PlannedSessions.sportType],
    workoutType = this[PlannedSessions.workoutType],
    trainingKind = this[PlannedSessions.trainingKind],
    title = this[PlannedSessions.title],
    description = this[PlannedSessions.description],
    targetDurationSeconds = this[PlannedSessions.targetDurationSeconds],
    targetDistanceMeters = this[PlannedSessions.targetDistanceMeters],
    targetIntensityType = this[PlannedSessions.targetIntensityType],
    targetIntensityValue = this[PlannedSessions.targetIntensityValue],
    trainingCourseId = this[PlannedSessions.trainingCourseId],
    sortOrder = this[PlannedSessions.sortOrder],
    racePriority = this[PlannedSessions.racePriority],
    sourceCompetitionId = this[PlannedSessions.sourceCompetitionId],
    sourceDay = this[PlannedSessions.sourceDay],
    skipReason = this[PlannedSessions.skipReason],
    skipNote = this[PlannedSessions.skipNote],
    isDeleted = this[PlannedSessions.isDeleted],
    updatedAt = this[PlannedSessions.updatedAt]
)
