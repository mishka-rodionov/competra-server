package com.competra.data.services

import com.competra.data.database.entity.diary.AzimuthLegResults
import com.competra.data.database.entity.diary.BikeDetails
import com.competra.data.database.entity.diary.PlannedSessions
import com.competra.data.database.entity.diary.RunDetails
import com.competra.data.database.entity.diary.SkiDetails
import com.competra.data.database.entity.diary.TrainingCourses
import com.competra.data.database.entity.diary.WorkoutLaps
import com.competra.data.database.entity.diary.WorkoutSourceLinks
import com.competra.data.database.entity.diary.Workouts
import com.competra.data.requests.diary.WorkoutLapDto
import com.competra.data.requests.diary.WorkoutRequest
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.util.UUID
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Круги тренировки (этап 4а) на H2 в режиме PostgreSQL: замена целиком, «нет поля — не трогать», надгробие. */
class WorkoutLapsDbTest {

    private lateinit var database: Database
    private val service = DiaryWorkoutService()
    private val user = "user-1"

    @BeforeTest
    fun setUp() {
        database = Database.connect(
            url = "jdbc:h2:mem:laps-${UUID.randomUUID()};MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
            driver = "org.h2.Driver"
        )
        transaction(database) {
            SchemaUtils.create(TrainingCourses, PlannedSessions, Workouts, AzimuthLegResults, WorkoutLaps, WorkoutSourceLinks, RunDetails, BikeDetails, SkiDetails)
        }
    }

    private fun request(id: Long? = null, laps: List<WorkoutLapDto>?, notes: String? = null) = WorkoutRequest(
        workoutId = id,
        sportType = "RUNNING",
        status = "COMPLETED",
        scheduledDate = null,
        startedAt = 1_781_416_800_000L,
        durationSeconds = 1200,
        distanceMeters = 3600,
        elevationGainMeters = 25,
        notes = notes,
        source = "FILE",
        laps = laps
    )

    private fun lap(index: Int, start: Int, end: Int, manual: Boolean = false) =
        WorkoutLapDto(lapIndex = index, startOffsetSeconds = start, endOffsetSeconds = end, distanceMeters = 1200, avgHeartRate = 140,
            avgPaceSecPerKm = 333, isManual = manual)

    @Test
    fun `laps are replaced as a whole and kept when the field is missing`() = runBlocking {
        val created = service.upsertAll(user, listOf(request(laps = listOf(lap(0, 0, 400, manual = true), lap(1, 400, 900), lap(2, 900, 1260))))).single()
        assertEquals(listOf(0, 1, 2), created.laps.map { it.lapIndex })
        assertTrue(created.laps.first().isManual)
        assertEquals("FILE", created.source)

        // Веб-редактор и старые версии не шлют laps — круги остаются.
        val edited = service.upsertAll(user, listOf(request(id = created.id, laps = null, notes = "Темповая"))).single()
        assertEquals(3, edited.laps.size)
        assertEquals("Темповая", edited.notes)

        // Новый список заменяет целиком; битые круги (отрицательный номер, конец раньше начала, повтор номера) отбрасываются.
        val replaced = service.upsertAll(
            user,
            listOf(request(id = created.id, laps = listOf(lap(0, 0, 600), lap(0, 0, 10), lap(-1, 0, 5), lap(1, 700, 650), lap(2, 600, 1200))))
        ).single()
        assertEquals(listOf(0 to 600, 2 to 1200), replaced.laps.map { it.lapIndex to it.endOffsetSeconds })

        val cleared = service.upsertAll(user, listOf(request(id = created.id, laps = emptyList()))).single()
        assertTrue(cleared.laps.isEmpty())
    }

    @Test
    fun `deleted workout loses its laps`() = runBlocking {
        val created = service.upsertAll(user, listOf(request(laps = listOf(lap(0, 0, 400), lap(1, 400, 900))))).single()
        assertTrue(service.deleteById(created.id, user))
        transaction(database) { assertEquals(0L, WorkoutLaps.selectAll().count()) }
        val tombstone = service.getByUser(user, includeDeleted = true).single()
        assertTrue(tombstone.isDeleted)
        assertTrue(tombstone.laps.isEmpty())
        // Правка удалённой тренировки круги не возвращает.
        service.upsertAll(user, listOf(request(id = created.id, laps = listOf(lap(0, 0, 400)))))
        transaction(database) { assertEquals(0L, WorkoutLaps.selectAll().count()) }
    }
}
