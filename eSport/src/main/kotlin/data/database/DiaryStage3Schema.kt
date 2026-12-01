package com.competra.data.database

import org.jetbrains.exposed.v1.jdbc.JdbcTransaction

/**
 * Колонки и индексы этапа 3 дневника (`training-plan-stages-3-4.md`) в уже существующих таблицах. Новые таблицы
 * (`seasons`, `training_blocks`, `plan_templates`) создаёт `SchemaUtils.create`.
 *
 * Вызывать при старте **до** любого `selectAll()` по `workouts`, `planned_sessions` и `competitions`
 * (например, `PlannedWorkoutsMigration`): Exposed перечисляет в запросе все колонки таблицы, и на базе без
 * новых колонок запрос падает. Идемпотентно.
 */
object DiaryStage3Schema {

    val STATEMENTS: List<String> = listOf(
        // 3в — старты в плане и тренировки-старты
        "ALTER TABLE planned_sessions ADD COLUMN IF NOT EXISTS race_priority VARCHAR(1)",
        "ALTER TABLE planned_sessions ADD COLUMN IF NOT EXISTS source_competition_id VARCHAR(200)",
        "ALTER TABLE planned_sessions ADD COLUMN IF NOT EXISTS source_day INTEGER",
        "CREATE UNIQUE INDEX IF NOT EXISTS uq_planned_sessions_source ON planned_sessions (user_id, source_competition_id, source_day)",
        "ALTER TABLE workouts ADD COLUMN IF NOT EXISTS source VARCHAR(20)",
        "ALTER TABLE workouts ADD COLUMN IF NOT EXISTS external_id VARCHAR(100)",
        "ALTER TABLE workouts ADD COLUMN IF NOT EXISTS source_competition_id VARCHAR(36)",
        "ALTER TABLE workouts ADD COLUMN IF NOT EXISTS external_note VARCHAR(300)",
        "ALTER TABLE workouts ADD COLUMN IF NOT EXISTS is_auto_created BOOLEAN NOT NULL DEFAULT FALSE",
        // Индекс uq_workouts_external (user_id, source, external_id) убран: внешние id переехали в
        // workout_source_links (`watch-sync.md`, раздел 10.1, DeviceSyncSchema).
        "ALTER TABLE competitions ADD COLUMN IF NOT EXISTS race_workouts_since BIGINT",
        // 3г — пропуск с причиной
        "ALTER TABLE planned_sessions ADD COLUMN IF NOT EXISTS skip_reason VARCHAR(20)",
        "ALTER TABLE planned_sessions ADD COLUMN IF NOT EXISTS skip_note VARCHAR(500)"
    )

    fun addColumns(transaction: JdbcTransaction) {
        STATEMENTS.forEach { transaction.exec(it) }
    }
}
