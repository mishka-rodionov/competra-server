package com.competra.data.services

import com.competra.data.database.PlannedWorkoutsMigration
import com.competra.data.database.entity.diary.AzimuthLegResults
import com.competra.data.database.entity.diary.WorkoutLaps
import com.competra.data.database.entity.diary.WorkoutSourceLinks
import com.competra.data.database.entity.diary.BikeDetails
import com.competra.data.database.entity.diary.PlannedSessions
import com.competra.data.database.entity.diary.RunDetails
import com.competra.data.database.entity.diary.SkiDetails
import com.competra.data.database.entity.diary.TrainingCourses
import com.competra.data.database.entity.diary.Workouts
import com.competra.data.requests.diary.PlannedSessionRequest
import com.competra.data.requests.diary.WorkoutRequest
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * План и факт на настоящей БД (H2 в режиме PostgreSQL): перевод старых PLANNED-тренировок при старте,
 * привязка тренировки к плану и мягкие удаления.
 */
class PlannedSessionsDbTest {

    private lateinit var database: Database
    private val user = "user-1"
    private val moscow = ZoneId.of("Europe/Moscow")

    @BeforeTest
    fun setUp() {
        database = Database.connect(
            url = "jdbc:h2:mem:plan-${UUID.randomUUID()};MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
            driver = "org.h2.Driver"
        )
        transaction(database) {
            SchemaUtils.create(TrainingCourses, PlannedSessions, Workouts, AzimuthLegResults, WorkoutLaps, WorkoutSourceLinks, RunDetails, BikeDetails, SkiDetails)
        }
    }

    private fun insertWorkout(status: String, scheduledDate: Long?, userId: String = user, notes: String? = null): Long =
        transaction(database) {
            Workouts.insert {
                it[Workouts.userId] = userId
                it[sportType] = "RUNNING"
                it[Workouts.status] = status
                it[Workouts.scheduledDate] = scheduledDate
                it[durationSeconds] = 3600
                it[Workouts.notes] = notes
                it[updatedAt] = 1L
            } get Workouts.id
        }

    private fun noonMs(date: String): Long = LocalDate.parse(date).atTime(12, 0).atZone(moscow).toInstant().toEpochMilli()

    @Test
    fun `planned workouts are converted once - repeated start creates no duplicates`() {
        val androidPlan = insertWorkout("PLANNED", noonMs("2026-12-03"), notes = "3×10′ Z4")
        // Веб сохранял дату плана как полночь UTC — в Москве это тот же день.
        val webPlan = insertWorkout("PLANNED", LocalDate.parse("2026-12-05").atStartOfDay(ZoneId.of("UTC")).toInstant().toEpochMilli())
        val completed = insertWorkout("COMPLETED", null)

        val first = transaction(database) { PlannedWorkoutsMigration.migrate(now = 100L) }
        val second = transaction(database) { PlannedWorkoutsMigration.migrate(now = 200L) }

        assertEquals(2, first)
        assertEquals(0, second)
        transaction(database) {
            val sessions = PlannedSessions.selectAll().toList()
            assertEquals(2, sessions.size)
            val byWorkout = sessions.associateBy { it[PlannedSessions.sourceWorkoutId] }
            assertEquals("2026-12-03", byWorkout[androidPlan]!![PlannedSessions.plannedDate])
            assertEquals("3×10′ Z4", byWorkout[androidPlan]!![PlannedSessions.description])
            assertEquals(3600, byWorkout[androidPlan]!![PlannedSessions.targetDurationSeconds])
            assertEquals("OTHER", byWorkout[androidPlan]!![PlannedSessions.workoutType])
            assertEquals(user, byWorkout[androidPlan]!![PlannedSessions.authorUserId])
            assertEquals("2026-12-05", byWorkout[webPlan]!![PlannedSessions.plannedDate])

            val deleted = Workouts.selectAll().associate { it[Workouts.id] to it[Workouts.isDeleted] }
            assertTrue(deleted.getValue(androidPlan))
            assertTrue(deleted.getValue(webPlan))
            assertFalse(deleted.getValue(completed))
        }
    }

    @Test
    fun `planned workout resent by an old app after conversion does not duplicate the plan`() {
        val plan = insertWorkout("PLANNED", noonMs("2026-12-03"))
        transaction(database) { PlannedWorkoutsMigration.migrate(now = 100L) }
        // Старая версия приложения прислала правку переведённой тренировки — удаление побеждает.
        runBlocking {
            DiaryWorkoutService().upsertAll(user, listOf(workoutRequest(plan, status = "PLANNED")))
        }
        assertEquals(0, transaction(database) { PlannedWorkoutsMigration.migrate(now = 300L) })
        assertEquals(1, transaction(database) { PlannedSessions.selectAll().count() })
    }

    @Test
    fun `linking a second workout to the plan moves the link, foreign plans are not linked`() = runBlocking {
        val plans = PlannedSessionService()
        val workouts = DiaryWorkoutService()
        val plan = plans.upsertAll(user, listOf(planRequest("2026-12-03"))).single()
        val foreignPlan = plans.upsertAll("user-2", listOf(planRequest("2026-12-03"))).single()

        val (first, second) = workouts.upsertAll(
            user,
            listOf(
                workoutRequest(null, plannedSessionId = plan.id, rpe = 6, workoutType = "EASY"),
                workoutRequest(null, plannedSessionId = plan.id, rpe = 11, workoutType = "SPRINT")
            )
        )
        val foreign = workouts.upsertAll(user, listOf(workoutRequest(null, plannedSessionId = foreignPlan.id))).single()

        val stored = workouts.getByUser(user).associateBy { it.id }
        assertNull(stored.getValue(first.id).plannedSessionId)
        assertEquals(plan.id, stored.getValue(second.id).plannedSessionId)
        assertEquals(6, stored.getValue(first.id).rpe)
        assertEquals("EASY", stored.getValue(first.id).workoutType)
        assertNull(stored.getValue(second.id).rpe)
        assertNull(stored.getValue(second.id).workoutType)
        assertNull(stored.getValue(foreign.id).plannedSessionId)
    }

    @Test
    fun `deleting a plan keeps the workout and clears its link, deleted plan is returned and not revived`() = runBlocking {
        val plans = PlannedSessionService()
        val workouts = DiaryWorkoutService()
        val plan = plans.upsertAll(user, listOf(planRequest("2026-12-03"))).single()
        val workout = workouts.upsertAll(user, listOf(workoutRequest(null, plannedSessionId = plan.id))).single()

        assertTrue(plans.markDeleted(plan.id, user))
        val revived = plans.upsertAll(user, listOf(planRequest("2026-12-04", id = plan.id))).single()

        assertTrue(revived.isDeleted)
        assertEquals("2026-12-03", revived.plannedDate)
        assertNull(workouts.getByUser(user).single { it.id == workout.id }.plannedSessionId)
        assertTrue(plans.getByUser(user, null, null).single().isDeleted)
        assertEquals(1, plans.getByUser(user, "2026-12-03", "2026-12-03").size)
        assertEquals(0, plans.getByUser(user, "2026-12-04", null).size)
    }

    @Test
    fun `deleted workout is a tombstone only for includeDeleted and is not revived by upsert`() = runBlocking {
        val workouts = DiaryWorkoutService()
        val workout = workouts.upsertAll(user, listOf(workoutRequest(null))).single()

        assertTrue(workouts.deleteById(workout.id, user))
        val resent = workouts.upsertAll(user, listOf(workoutRequest(workout.id))).single()

        assertTrue(resent.isDeleted)
        assertTrue(workouts.getByUser(user).isEmpty())
        val tombstone = workouts.getByUser(user, includeDeleted = true).single()
        assertTrue(tombstone.isDeleted)
        assertNull(tombstone.trackEncoded)
        transaction(database) {
            assertTrue(Workouts.selectAll().where { Workouts.id eq workout.id }.single()[Workouts.isDeleted])
        }
    }

    private fun planRequest(date: String, id: Long? = null) = PlannedSessionRequest(
        plannedSessionId = id,
        plannedDate = date,
        sportType = "RUNNING",
        workoutType = "INTERVALS",
        title = "3×10′ Z4",
        targetDurationSeconds = 3600,
        targetIntensityType = "HEART_RATE_ZONE",
        targetIntensityValue = 4
    )

    private fun workoutRequest(
        id: Long?,
        status: String = "COMPLETED",
        plannedSessionId: Long? = null,
        rpe: Int? = null,
        workoutType: String? = null
    ) = WorkoutRequest(
        workoutId = id,
        sportType = "RUNNING",
        status = status,
        scheduledDate = null,
        startedAt = 1_764_000_000_000L,
        durationSeconds = 3600,
        distanceMeters = 10_000,
        elevationGainMeters = null,
        notes = null,
        trackEncoded = "track",
        plannedSessionId = plannedSessionId,
        workoutType = workoutType,
        rpe = rpe
    )
}
