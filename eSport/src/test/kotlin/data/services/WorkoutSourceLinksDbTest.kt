package com.competra.data.services

import com.competra.data.database.DeviceSyncSchema
import com.competra.data.database.entity.diary.AzimuthLegResults
import com.competra.data.database.entity.diary.BikeDetails
import com.competra.data.database.entity.diary.PlannedSessions
import com.competra.data.database.entity.diary.RunDetails
import com.competra.data.database.entity.diary.SkiDetails
import com.competra.data.database.entity.diary.TrainingCourses
import com.competra.data.database.entity.diary.UserDeviceSyncConsents
import com.competra.data.database.entity.diary.WorkoutLaps
import com.competra.data.database.entity.diary.WorkoutSourceLinks
import com.competra.data.database.entity.diary.Workouts
import com.competra.data.requests.diary.WorkoutRequest
import com.competra.data.requests.diary.WorkoutSourceLinkDto
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.util.UUID
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * Тренировки с часов через Health Connect (`watch-sync.md`, этап И1) на H2 в режиме PostgreSQL: источник и
 * приложение-источник, связи с внешними id, повторная запись без дубля, надгробие, перенос старых внешних id.
 */
class WorkoutSourceLinksDbTest {

    private lateinit var database: Database
    private val service = DiaryWorkoutService()
    private val user = "user-1"

    @BeforeTest
    fun setUp() {
        database = Database.connect(
            url = "jdbc:h2:mem:links-${UUID.randomUUID()};MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
            driver = "org.h2.Driver"
        )
        transaction(database) {
            SchemaUtils.create(
                UserDeviceSyncConsents, TrainingCourses, PlannedSessions, Workouts, AzimuthLegResults, WorkoutLaps,
                WorkoutSourceLinks, RunDetails, BikeDetails, SkiDetails
            )
        }
    }

    private fun request(
        id: Long? = null,
        links: List<WorkoutSourceLinkDto>? = listOf(WorkoutSourceLinkDto("HEALTH_CONNECT", "hc-1")),
        source: String? = "HEALTH_CONNECT",
        sourceApp: String? = "Garmin Connect",
        duration: Int = 3600,
        rpe: Int? = null
    ) = WorkoutRequest(
        workoutId = id, sportType = "RUNNING", status = "COMPLETED", scheduledDate = null, startedAt = 1_781_416_800_000L,
        durationSeconds = duration, distanceMeters = 10_000, elevationGainMeters = null, notes = null, rpe = rpe,
        source = source, sourceApp = sourceApp, sourceLinks = links
    )

    @Test
    fun `health connect workout keeps source, app and link`() = runBlocking<Unit> {
        val saved = service.upsertAll(user, listOf(request())).single()
        assertEquals("HEALTH_CONNECT", saved.source)
        assertEquals("Garmin Connect", saved.sourceApp)
        assertEquals("hc-1", saved.externalId)
        assertEquals(listOf("HEALTH_CONNECT" to "hc-1"), saved.sourceLinks.map { it.source to it.externalId })

        // Веб-редактор не шлёт sourceApp и sourceLinks — они остаются.
        val edited = service.upsertAll(user, listOf(request(id = saved.id, links = null, source = null, sourceApp = null, rpe = 6))).single()
        assertEquals("Garmin Connect", edited.sourceApp)
        assertEquals("HEALTH_CONNECT", edited.source)
        assertEquals(1, edited.sourceLinks.size)
        assertEquals(6, edited.rpe)
    }

    @Test
    fun `the same record sent again without id updates the workout instead of a duplicate`() = runBlocking<Unit> {
        val first = service.upsertAll(user, listOf(request())).single()
        val again = service.upsertAll(user, listOf(request(duration = 3500))).single()
        assertEquals(first.id, again.id)
        assertEquals(3500, again.durationSeconds)
        assertEquals(1, service.getByUser(user).size)
        // Другой пользователь с тем же id записи — своя тренировка.
        val other = service.upsertAll("user-2", listOf(request())).single()
        assertTrue(other.id != first.id)
    }

    @Test
    fun `deleted watch workout is not restored by a repeated import`() = runBlocking<Unit> {
        val saved = service.upsertAll(user, listOf(request())).single()
        service.deleteById(saved.id, user)
        val again = service.upsertAll(user, listOf(request())).single()
        assertEquals(saved.id, again.id)
        assertTrue(again.isDeleted)
        assertTrue(service.getByUser(user).isEmpty())
        // Надгробие отдаёт связи — телефон запомнит, что запись удалена.
        assertEquals(listOf("hc-1"), service.getByUser(user, includeDeleted = true).single().sourceLinks.map { it.externalId })
    }

    @Test
    fun `links are replaced as a whole, moved between workouts, server sources are ignored`() = runBlocking<Unit> {
        val a = service.upsertAll(user, listOf(request())).single()
        val b = service.upsertAll(user, listOf(request(links = listOf(WorkoutSourceLinkDto("HEALTH_CONNECT", "hc-2")), source = "APP"))).single()
        assertEquals("APP", b.source)
        assertNull(b.externalId)

        // Объединение на телефоне: id записи hc-1 переходит к тренировке b.
        val merged = service.upsertAll(
            user,
            listOf(
                request(
                    id = b.id, source = "APP",
                    links = listOf(
                        WorkoutSourceLinkDto("HEALTH_CONNECT", "hc-1"), WorkoutSourceLinkDto("HEALTH_CONNECT", "hc-2"),
                        WorkoutSourceLinkDto("HEALTH_CONNECT", "hc-2"), WorkoutSourceLinkDto("HEALTH_CONNECT", " "),
                        WorkoutSourceLinkDto("COMPETITION", "participant-1"), WorkoutSourceLinkDto("POLAR", "p-1")
                    )
                )
            )
        ).single()
        assertEquals(listOf("hc-1", "hc-2"), merged.sourceLinks.map { it.externalId })
        assertTrue(service.getByUser(user).first { it.id == a.id }.sourceLinks.isEmpty())

        // COMPETITION и POLAR как источник от клиента не принимаются — остаётся прежний.
        val polar = service.upsertAll(user, listOf(request(id = b.id, links = null, source = "POLAR"))).single()
        assertEquals("APP", polar.source)

        val cleared = service.upsertAll(user, listOf(request(id = b.id, links = emptyList(), source = "APP"))).single()
        assertTrue(cleared.sourceLinks.isEmpty())
    }

    @Test
    fun `startup moves existing external ids into links once`() {
        transaction(database) {
            Workouts.insert {
                it[userId] = user
                it[sportType] = "ORIENTEERING"
                it[status] = "COMPLETED"
                it[workoutSource] = "COMPETITION"
                it[externalId] = "participant-7"
                it[updatedAt] = 5L
            }
            Workouts.insert {
                it[userId] = user
                it[sportType] = "RUNNING"
                it[status] = "COMPLETED"
                it[workoutSource] = "APP"
            }
            DeviceSyncSchema.apply(this)
            DeviceSyncSchema.apply(this)
            val links = WorkoutSourceLinks.selectAll().toList()
            assertEquals(listOf("COMPETITION" to "participant-7"), links.map { it[WorkoutSourceLinks.linkSource] to it[WorkoutSourceLinks.externalId] })
            assertEquals(5L, links.single()[WorkoutSourceLinks.createdAt])
        }
    }
}
