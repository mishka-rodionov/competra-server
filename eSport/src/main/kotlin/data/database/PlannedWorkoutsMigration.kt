package com.competra.data.database

import com.competra.data.database.entity.diary.PlannedSessions
import com.competra.data.database.entity.diary.Workouts
import com.competra.domain.diary.PlannedSessions as PlanRules
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import java.time.Instant
import java.time.ZoneId

/**
 * Перевод старых тренировок со статусом `PLANNED` в плановые (`planned_sessions`) — при старте сервера,
 * как перевод азимута в `ORIENTEERING` (спека `training-plan.md`, решение 3 раздела 12). Переводит
 * **только сервер**: телефон свои `PLANNED` помечает удалёнными и получает плановые синком.
 *
 * Каждая переведённая тренировка мягко удаляется (`is_deleted`), поэтому повторный запуск её не
 * находит; плюс плановая помнит исходную тренировку (`source_workout_id`) — дублей не бывает, даже если
 * старая версия приложения снова прислала эту тренировку.
 */
object PlannedWorkoutsMigration {

    /**
     * Пояс, в котором дата плана (`scheduled_date`, Unix ms) превращается в день. Пользователи —
     * в России; Android ставил полдень местного дня, веб — полночь UTC, и для поясов от UTC до UTC+12
     * оба значения в московском времени дают тот же день.
     */
    val PLAN_DATE_ZONE: ZoneId = ZoneId.of("Europe/Moscow")

    private const val PLANNED_STATUS = "PLANNED"

    /** Переводит и возвращает число созданных плановых. Вызывать внутри транзакции. */
    fun migrate(now: Long = System.currentTimeMillis(), zone: ZoneId = PLAN_DATE_ZONE): Int {
        val planned = Workouts.selectAll()
            .where { (Workouts.status eq PLANNED_STATUS) and (Workouts.isDeleted eq false) }
            .toList()
        if (planned.isEmpty()) return 0

        val alreadyConverted = PlannedSessions.selectAll()
            .where { PlannedSessions.sourceWorkoutId inList planned.map { it[Workouts.id] } }
            .mapNotNull { it[PlannedSessions.sourceWorkoutId] }
            .toSet()

        var created = 0
        for (row in planned) {
            val workoutId = row[Workouts.id]
            if (workoutId !in alreadyConverted) {
                val dateMs = row[Workouts.scheduledDate] ?: row[Workouts.startedAt] ?: row[Workouts.updatedAt]
                val plannedDate = Instant.ofEpochMilli(dateMs).atZone(zone).toLocalDate().toString()
                PlannedSessions.insert {
                    it[userId] = row[Workouts.userId]
                    it[authorUserId] = row[Workouts.userId]
                    it[PlannedSessions.plannedDate] = plannedDate
                    it[sportType] = row[Workouts.sportType]
                    it[workoutType] = PlanRules.plannedWorkoutTypeOf(row[Workouts.workoutType]).name
                    it[trainingKind] = row[Workouts.trainingKind]
                    it[description] = PlanRules.descriptionOf(row[Workouts.notes])
                    it[targetDurationSeconds] = PlanRules.targetDurationOf(row[Workouts.durationSeconds])
                    it[targetDistanceMeters] = PlanRules.targetDistanceOf(row[Workouts.distanceMeters])
                    it[trainingCourseId] = row[Workouts.trainingCourseId]
                    it[sourceWorkoutId] = workoutId
                    it[updatedAt] = now
                }
                created++
            }
            Workouts.update({ Workouts.id eq workoutId }) {
                it[isDeleted] = true
                it[updatedAt] = now
            }
        }
        return created
    }
}
