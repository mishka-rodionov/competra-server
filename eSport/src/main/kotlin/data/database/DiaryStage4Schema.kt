package com.competra.data.database

import org.jetbrains.exposed.v1.jdbc.JdbcTransaction

/**
 * Колонки этапа 4 дневника (`training-plan-stages-3-4.md`, раздел 13.5) в уже существующих таблицах: ручные зоны
 * тренировки (4е). Новые таблицы этапа 4 (`workout_laps`) создаёт `SchemaUtils.create`.
 *
 * Вызывать при старте **до** любого `selectAll()` по `workouts` (как [DiaryStage3Schema] и [DeviceSyncSchema]):
 * Exposed перечисляет в запросе все колонки, и на базе без новой колонки запрос падает. Идемпотентно.
 */
object DiaryStage4Schema {

    val STATEMENTS: List<String> = listOf(
        // 4е — время по зонам вручную, JSON из пяти целых секунд Z1..Z5; NULL — не введены
        "ALTER TABLE workouts ADD COLUMN IF NOT EXISTS manual_zone_seconds TEXT"
    )

    fun apply(transaction: JdbcTransaction) {
        STATEMENTS.forEach { transaction.exec(it) }
    }
}
