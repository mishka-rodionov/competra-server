package com.competra.data.services

import com.competra.data.database.DiaryStage4Schema
import com.competra.data.database.entity.diary.AzimuthLegResults
import com.competra.data.database.entity.diary.BikeDetails
import com.competra.data.database.entity.diary.PlannedSessions
import com.competra.data.database.entity.diary.RunDetails
import com.competra.data.database.entity.diary.SkiDetails
import com.competra.data.database.entity.diary.TrainingCourses
import com.competra.data.database.entity.diary.WorkoutLaps
import com.competra.data.database.entity.diary.WorkoutSourceLinks
import com.competra.data.database.entity.diary.Workouts
import com.competra.data.requests.diary.WorkoutRequest
import com.competra.domain.diary.ManualZones
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.util.UUID
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * Ручные зоны тренировки (`training-plan-stages-3-4.md`, этап 4е, раздел 13.5) на H2 в режиме PostgreSQL: пять
 * значений ≥ 0 сохраняются JSON, иначе — `null`; поле заменяется при каждом сохранении; колонка добавляется
 * идемпотентно.
 */
class ManualZonesDbTest {

    private lateinit var database: Database
    private val service = DiaryWorkoutService()
    private val user = "user-1"

    @BeforeTest
    fun setUp() {
        database = Database.connect(
            url = "jdbc:h2:mem:zones-${UUID.randomUUID()};MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
            driver = "org.h2.Driver"
        )
        transaction(database) {
            SchemaUtils.create(
                TrainingCourses, PlannedSessions, Workouts, AzimuthLegResults, WorkoutLaps, WorkoutSourceLinks,
                RunDetails, BikeDetails, SkiDetails
            )
        }
    }

    private fun request(id: Long? = null, zones: List<Int>?) = WorkoutRequest(
        workoutId = id, sportType = "RUNNING", status = "COMPLETED", scheduledDate = null, startedAt = 1_781_416_800_000L,
        durationSeconds = 2400, distanceMeters = 6_000, elevationGainMeters = null, notes = null,
        manualZoneSeconds = zones
    )

    private fun storedJson(id: Long): String? = transaction(database) {
        Workouts.selectAll().single { it[Workouts.id] == id }[Workouts.manualZoneSeconds]
    }

    @Test
    fun `five non-negative values are stored as json and returned`() = runBlocking<Unit> {
        val saved = service.upsertAll(user, listOf(request(zones = listOf(0, 1800, 600, 0, 0)))).single()
        assertEquals(listOf(0, 1800, 600, 0, 0), saved.manualZoneSeconds)
        assertEquals("[0,1800,600,0,0]", storedJson(saved.id))
        assertEquals(listOf(0, 1800, 600, 0, 0), service.getByUser(user).single().manualZoneSeconds)
    }

    @Test
    fun `wrong count or negative value is stored as null`() = runBlocking<Unit> {
        listOf(listOf(0, 1800, 600, 0), listOf(0, 1800, 600, 0, 0, 0), listOf(0, -60, 600, 0, 0), emptyList()).forEach { zones ->
            val saved = service.upsertAll(user, listOf(request(zones = zones))).single()
            assertNull(saved.manualZoneSeconds, zones.toString())
            assertNull(storedJson(saved.id), zones.toString())
        }
    }

    @Test
    fun `field is replaced on every save, missing field clears it`() = runBlocking<Unit> {
        val saved = service.upsertAll(user, listOf(request(zones = listOf(0, 2400, 0, 0, 0)))).single()
        val edited = service.upsertAll(user, listOf(request(id = saved.id, zones = listOf(300, 600, 0, 1200, 300)))).single()
        assertEquals(listOf(300, 600, 0, 1200, 300), edited.manualZoneSeconds)
        val cleared = service.upsertAll(user, listOf(request(id = saved.id, zones = null))).single()
        assertNull(cleared.manualZoneSeconds)
    }

    @Test
    fun `column is added idempotently, broken json reads as null`() {
        transaction(database) {
            exec("ALTER TABLE workouts DROP COLUMN manual_zone_seconds")
            DiaryStage4Schema.apply(this)
            DiaryStage4Schema.apply(this)
        }
        assertEquals(listOf(0, 1800, 600, 0, 0), ManualZones.fromJson(" [0, 1800,600,0,0] "))
        assertNull(ManualZones.fromJson("[0,a,600,0,0]"))
        assertNull(ManualZones.fromJson("[0,1800,600]"))
        assertNull(ManualZones.fromJson(null))
    }
}
