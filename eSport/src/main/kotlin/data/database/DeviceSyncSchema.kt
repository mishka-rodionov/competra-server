package com.competra.data.database

import org.jetbrains.exposed.v1.jdbc.JdbcTransaction

/**
 * Колонки и перенос данных этапа И1 синхронизации с часов (`watch-sync.md`, раздел 10.1). Таблицы
 * `workout_source_links` и `device_connections` создаёт `SchemaUtils.create` — до этого вызова.
 *
 * Вызывать при старте **до** любого `selectAll()` по `workouts` (как [DiaryStage3Schema]): Exposed перечисляет в
 * запросе все колонки, и на базе без `source_app` запрос падает. Идемпотентно.
 */
object DeviceSyncSchema {

    val STATEMENTS: List<String> = listOf(
        "ALTER TABLE workouts ADD COLUMN IF NOT EXISTS source_app VARCHAR(100)",
        "ALTER TABLE users ADD COLUMN IF NOT EXISTS device_sync_consent_at BIGINT",
        // Внешние id переезжают в workout_source_links (раздел 10.1): переносим тренировки-старты этапа 3в. Повторный
        // запуск ничего не добавляет — уже перенесённые пропускаются.
        "INSERT INTO workout_source_links (workout_id, user_id, source, external_id, created_at) " +
            "SELECT w.id, w.user_id, w.source, w.external_id, w.updated_at FROM workouts w " +
            "WHERE w.external_id IS NOT NULL AND w.source IS NOT NULL AND NOT EXISTS (" +
            "SELECT 1 FROM workout_source_links l WHERE l.user_id = w.user_id AND l.source = w.source AND l.external_id = w.external_id)",
        // Уникальность теперь держит ключ workout_source_links; workouts.external_id — копия для API.
        "DROP INDEX IF EXISTS uq_workouts_external"
    )

    fun apply(transaction: JdbcTransaction) {
        STATEMENTS.forEach { transaction.exec(it) }
    }
}
