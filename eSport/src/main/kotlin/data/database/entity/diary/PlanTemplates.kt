package com.competra.data.database.entity.diary

import org.jetbrains.exposed.v1.core.Table

/**
 * Шаблон недели плана (спека `training-plan-stages-3-4.md`, раздел 5.6): «Базовая неделя 6 ч». Плановые по дням
 * недели — JSON-списком `TemplateSession` в [sessions]. Удаление мягкое, синк — upsert без 409.
 */
object PlanTemplates : Table("plan_templates") {
    val id = long("id").autoIncrement()
    val userId = varchar("user_id", 200)
    /** Кто составил шаблон. Задел под тренера: пока равен [userId]. */
    val authorUserId = varchar("author_user_id", 200)
    val title = varchar("title", 200)
    /** JSON-список плановых шаблона: день недели (1 — пн), порядок, вид спорта, тип, цели. */
    val sessions = text("sessions")
    val isDeleted = bool("is_deleted").default(false)
    val updatedAt = long("updated_at").default(0L)

    override val primaryKey = PrimaryKey(id)

    init {
        index("idx_plan_templates_user", false, userId)
    }
}
