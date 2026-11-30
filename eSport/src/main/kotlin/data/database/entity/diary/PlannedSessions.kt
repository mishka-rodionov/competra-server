package com.competra.data.database.entity.diary

import org.jetbrains.exposed.v1.core.ReferenceOption
import org.jetbrains.exposed.v1.core.Table

/**
 * Плановая тренировка дневника — задание на день (спека `training-plan.md`, раздел 6.1). Отдельная
 * сущность, а не статус `PLANNED` у тренировки: у плана свои поля, выполнение его не затирает.
 * Выполненная тренировка ссылается на плановую (`workouts.planned_session_id`).
 *
 * Статус («Выполнена» / «Пропущена» / «Сегодня» / «Впереди») не хранится — его выводят клиенты.
 * Удаление мягкое ([isDeleted]): удалённые отдаются в GET, по ним клиенты синхронизируют удаление.
 */
object PlannedSessions : Table("planned_sessions") {
    val id = long("id").autoIncrement()
    val userId = varchar("user_id", 200)
    /** Кто составил план. Задел под тренера: в этапе 2 всегда равен [userId]. */
    val authorUserId = varchar("author_user_id", 200)
    /** День `YYYY-MM-DD` — не Unix ms: план — это день, а не момент. */
    val plannedDate = varchar("planned_date", 10)
    val sportType = varchar("sport_type", 20)
    /** EASY / LONG / TEMPO / INTERVALS / TECHNIQUE / STRENGTH / RECOVERY / RACE / OTHER. */
    val workoutType = varchar("workout_type", 20)
    /** REGULAR / AZIMUTH — как у тренировки. */
    val trainingKind = varchar("training_kind", 20).default("REGULAR")
    val title = varchar("title", 200).nullable()
    val description = text("description").nullable()
    val targetDurationSeconds = integer("target_duration_s").nullable()
    val targetDistanceMeters = integer("target_distance_m").nullable()
    /** HEART_RATE_ZONE / RPE; значение — в [targetIntensityValue]. */
    val targetIntensityType = varchar("target_intensity_type", 20).nullable()
    val targetIntensityValue = integer("target_intensity_value").nullable()
    /** Тренировочная дистанция азимута (того же владельца), выбранная заранее. */
    val trainingCourseId = long("training_course_id")
        .references(TrainingCourses.id, onDelete = ReferenceOption.SET_NULL)
        .nullable()
    /** Порядок в дне (утро / вечер). */
    val sortOrder = integer("sort_order").default(0)
    /** PLANNED-тренировка, из которой плановая сделана при старте сервера (без FK: тренировка — надгробие). */
    val sourceWorkoutId = long("source_workout_id").nullable()
    /** Приоритет старта A / B / C у плановой типа RACE (этап 3в); `null` — не задан. */
    val racePriority = varchar("race_priority", 1).nullable()
    /** Соревнование Competra, из регистрации на которое сервер создал эту плановую `RACE`. */
    val sourceCompetitionId = varchar("source_competition_id", 200).nullable()
    /** День многодневного соревнования (0 — первый). */
    val sourceDay = integer("source_day").nullable()
    /** Причина пропуска (`SkipReason`, этап 3г); статус «Пропущена: болезнь» выводят клиенты. */
    val skipReason = varchar("skip_reason", 20).nullable()
    val skipNote = varchar("skip_note", 500).nullable()
    val isDeleted = bool("is_deleted").default(false)
    val updatedAt = long("updated_at").default(0L)

    override val primaryKey = PrimaryKey(id)

    init {
        index("idx_planned_sessions_user_date", false, userId, plannedDate)
        // Одна плановая на день соревнования; у обычных плановых sourceCompetitionId = NULL и не конфликтует.
        uniqueIndex("uq_planned_sessions_source", userId, sourceCompetitionId, sourceDay)
    }
}
