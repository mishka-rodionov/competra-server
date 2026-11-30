package com.competra.data.database.entity.diary

import org.jetbrains.exposed.v1.core.ReferenceOption
import org.jetbrains.exposed.v1.core.Table

/**
 * Сезон дневника — отрезок дат с целью (спека `training-plan-stages-3-4.md`, раздел 3.1). Даты — дни
 * `YYYY-MM-DD`. Сезоны одного спортсмена могут пересекаться. Удаление мягкое, синк — upsert без 409.
 */
object Seasons : Table("seasons") {
    val id = long("id").autoIncrement()
    val userId = varchar("user_id", 200)
    /** Кто составил план. Задел под тренера: пока равен [userId]. */
    val authorUserId = varchar("author_user_id", 200)
    val title = varchar("title", 200)
    val startDate = varchar("start_date", 10)
    val endDate = varchar("end_date", 10)
    val goal = varchar("goal", 500).nullable()
    val isDeleted = bool("is_deleted").default(false)
    val updatedAt = long("updated_at").default(0L)

    override val primaryKey = PrimaryKey(id)

    init {
        index("idx_seasons_user", false, userId)
    }
}

/**
 * Блок плана: 1–8 целых недель с фазой и целевым объёмом недели. Может быть вне сезона ([seasonId] `null`).
 * Пересечения блоков сервер не проверяет — их показывает клиент.
 */
object TrainingBlocks : Table("training_blocks") {
    val id = long("id").autoIncrement()
    val userId = varchar("user_id", 200)
    val authorUserId = varchar("author_user_id", 200)
    val seasonId = long("season_id").references(Seasons.id, onDelete = ReferenceOption.SET_NULL).nullable()
    /** Понедельник первой недели. */
    val startDate = varchar("start_date", 10)
    /** Воскресенье последней недели. */
    val endDate = varchar("end_date", 10)
    /** BASE / BUILD / PEAK / RACE / RECOVERY / TRANSITION. */
    val phase = varchar("phase", 20)
    val title = varchar("title", 200).nullable()
    val targetWeeklyDurationSeconds = integer("target_weekly_duration_s").nullable()
    /** Доли Z1..Z5 в процентах JSON-ом `[80,10,5,3,2]`, сумма 100. */
    val targetZoneShare = varchar("target_zone_share", 40).nullable()
    val notes = text("notes").nullable()
    val isDeleted = bool("is_deleted").default(false)
    val updatedAt = long("updated_at").default(0L)

    override val primaryKey = PrimaryKey(id)

    init {
        index("idx_training_blocks_user_date", false, userId, startDate)
    }
}
