package com.competra.data.services

import com.competra.data.database.DiaryStage3Schema
import com.competra.data.database.PlannedWorkoutsMigration
import com.competra.data.database.entity.Competitions
import com.competra.data.database.entity.OrienteeringParticipants
import com.competra.data.database.entity.diary.AzimuthLegResults
import com.competra.data.database.entity.diary.PlannedSessions
import com.competra.data.database.entity.diary.TrainingCourses
import com.competra.data.database.entity.diary.Workouts
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.util.UUID
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails

/**
 * Старт сервера на базе прошлого релиза (этап 2, без колонок этапа 3): колонки добавляются до перевода
 * PLANNED-тренировок и перевода регистраций. 30.11.2026 прод не стартовал — перевод PLANNED шёл раньше ALTER,
 * а `Workouts.selectAll()` перечислял ещё не созданные колонки.
 */
class DiaryStage3SchemaTest {

    private lateinit var database: Database

    @BeforeTest
    fun setUp() {
        database = Database.connect(
            url = "jdbc:h2:mem:stage3-${UUID.randomUUID()};MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
            driver = "org.h2.Driver"
        )
        transaction(database) {
            SchemaUtils.create(Competitions, OrienteeringParticipants, TrainingCourses, PlannedSessions, Workouts, AzimuthLegResults)
            // Схема этапа 2: без колонок и индексов этапа 3.
            // Exposed в H2 создаёт уникальный индекс ограничением таблицы.
            exec("ALTER TABLE planned_sessions DROP CONSTRAINT IF EXISTS uq_planned_sessions_source")
            exec("ALTER TABLE workouts DROP CONSTRAINT IF EXISTS uq_workouts_external")
            exec("DROP INDEX IF EXISTS uq_planned_sessions_source")
            exec("DROP INDEX IF EXISTS uq_workouts_external")
            listOf("race_priority", "source_competition_id", "source_day", "skip_reason", "skip_note")
                .forEach { exec("ALTER TABLE planned_sessions DROP COLUMN $it") }
            listOf("source", "external_id", "source_competition_id", "external_note", "is_auto_created")
                .forEach { exec("ALTER TABLE workouts DROP COLUMN $it") }
            exec("ALTER TABLE competitions DROP COLUMN race_workouts_since")
            exec(
                "INSERT INTO workouts (user_id, sport_type, status, scheduled_date, duration_seconds, training_kind, " +
                    "is_deleted, updated_at) VALUES ('u1', 'RUNNING', 'PLANNED', 1796040000000, 3600, 'REGULAR', FALSE, 1)"
            )
        }
    }

    @Test
    fun `planned workouts conversion fails on the old schema without stage 3 columns`() {
        assertFails { transaction(database) { PlannedWorkoutsMigration.migrate(now = 10L) } }
    }

    @Test
    fun `stage 3 columns first - startup migrations succeed and are idempotent`() {
        transaction(database) {
            DiaryStage3Schema.addColumns(this)
            DiaryStage3Schema.addColumns(this)
            assertEquals(1, PlannedWorkoutsMigration.migrate(now = 10L))
            assertEquals(0, RacePlans.migrateExisting(now = 10L))
        }
    }
}
