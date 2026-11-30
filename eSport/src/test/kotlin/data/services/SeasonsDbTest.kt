package com.competra.data.services

import com.competra.data.database.entity.diary.Seasons
import com.competra.data.database.entity.diary.TrainingBlocks
import com.competra.data.requests.diary.SeasonRequest
import com.competra.data.requests.diary.TrainingBlockRequest
import io.ktor.server.plugins.BadRequestException
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.util.UUID
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Сезоны и блоки плана (этап 3а) на H2: upsert без 409, мягкое удаление, только свои. */
class SeasonsDbTest {

    private val user = "athlete"

    @BeforeTest
    fun setUp() {
        val database = Database.connect(
            url = "jdbc:h2:mem:season-${UUID.randomUUID()};MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
            driver = "org.h2.Driver"
        )
        transaction(database) { SchemaUtils.create(Seasons, TrainingBlocks) }
    }

    private val service = SeasonService()

    @Test
    fun `season and blocks are saved, deleting the season leaves blocks outside it`() = runBlocking {
        val season = service.upsertSeasons(user, listOf(SeasonRequest(null, "Сезон 2027", "2026-11-01", "2027-10-31", "ЧР"))).single()
        val block = service.upsertBlocks(
            user,
            listOf(
                TrainingBlockRequest(
                    null, season.id, "2026-11-04", "2026-11-27", "BASE", "Объём", 6 * 3600, listOf(80, 10, 5, 3, 2)
                )
            )
        ).single()
        assertEquals("2026-11-02", block.startDate)
        assertEquals("2026-11-29", block.endDate)
        assertEquals(listOf(80, 10, 5, 3, 2), block.targetZoneShare)
        assertEquals(season.id, block.seasonId)

        // Чужой сезон не принимается.
        val foreign = service.upsertSeasons("other", listOf(SeasonRequest(null, "Чужой", "2026-11-01", "2027-10-31"))).single()
        val outside = service.upsertBlocks(user, listOf(TrainingBlockRequest(null, foreign.id, "2026-12-07", "2026-12-13", "BUILD"))).single()
        assertNull(outside.seasonId)

        service.deleteSeason(season.id, user)
        assertTrue(service.getSeasons(user).single().isDeleted)
        assertNull(service.getBlocks(user, null, null).first { it.id == block.id }.seasonId)
        // Правка удалённого сезона его не восстанавливает.
        val edited = service.upsertSeasons(user, listOf(SeasonRequest(season.id, "Новое", "2026-11-01", "2027-10-31"))).single()
        assertTrue(edited.isDeleted)
    }

    @Test
    fun `blocks are filtered by range and rejected when too long or with unknown phase`() = runBlocking {
        service.upsertBlocks(user, listOf(TrainingBlockRequest(null, null, "2026-11-02", "2026-11-29", "BASE")))
        service.upsertBlocks(user, listOf(TrainingBlockRequest(null, null, "2027-03-01", "2027-03-14", "PEAK")))
        assertEquals(listOf("BASE"), service.getBlocks(user, "2026-11-20", "2026-12-31").map { it.phase })
        assertEquals(0, service.getBlocks("other", null, null).size)
        assertFailsWith<BadRequestException> {
            service.upsertBlocks(user, listOf(TrainingBlockRequest(null, null, "2026-11-02", "2027-02-28", "BASE")))
        }
        assertFailsWith<BadRequestException> {
            service.upsertBlocks(user, listOf(TrainingBlockRequest(null, null, "2026-11-02", "2026-11-08", "TAPER")))
        }
        service.deleteBlock(service.getBlocks(user, null, null).first().id, user)
        assertTrue(service.getBlocks(user, null, null).first().isDeleted)
    }
}

/** Шаблоны недели и пропуск с причиной (этап 3г–3д) на H2. */
class PlanTemplatesDbTest {

    private val user = "athlete"

    @BeforeTest
    fun setUp() {
        val database = Database.connect(
            url = "jdbc:h2:mem:tpl-${UUID.randomUUID()};MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
            driver = "org.h2.Driver"
        )
        transaction(database) {
            SchemaUtils.create(
                com.competra.data.database.entity.diary.PlanTemplates,
                com.competra.data.database.entity.diary.TrainingCourses,
                com.competra.data.database.entity.diary.PlannedSessions
            )
        }
    }

    @Test
    fun `template sessions are normalized and soft-deleted templates stay tombstones`() = runBlocking {
        val service = PlanTemplateService()
        val saved = service.upsertAll(
            user,
            listOf(
                com.competra.data.requests.diary.PlanTemplateRequest(
                    null, "Базовая неделя 6 ч",
                    listOf(
                        com.competra.data.requests.diary.TemplateSessionDto(3, 0, "RUNNING", "INTERVALS", targetDurationSeconds = 3600, targetIntensityType = "HEART_RATE_ZONE", targetIntensityValue = 9),
                        com.competra.data.requests.diary.TemplateSessionDto(1, 0, "RUNNING", "SPRINT", targetDurationSeconds = 2700),
                        com.competra.data.requests.diary.TemplateSessionDto(8, 0, "RUNNING", "EASY"),
                        com.competra.data.requests.diary.TemplateSessionDto(2, 0, null, "EASY")
                    )
                )
            )
        ).single()
        assertEquals(listOf(1, 3), saved.sessions.map { it.dayOfWeek })
        assertEquals("OTHER", saved.sessions[0].workoutType)
        assertNull(saved.sessions[1].targetIntensityType, "зона 9 — вне шкалы")
        assertEquals(saved, service.getByUser(user).single())
        assertTrue(service.getByUser("other").isEmpty())
        service.markDeleted(saved.id, user)
        val edited = service.upsertAll(user, listOf(com.competra.data.requests.diary.PlanTemplateRequest(saved.id, "Новое", emptyList()))).single()
        assertTrue(edited.isDeleted)
        assertEquals("Базовая неделя 6 ч", edited.title)
    }

    @Test
    fun `skip reason is stored with its note, unknown reason becomes OTHER, no reason clears the note`() = runBlocking {
        val plans = PlannedSessionService()
        val plan = plans.upsertAll(
            user,
            listOf(com.competra.data.requests.diary.PlannedSessionRequest(null, "2026-12-03", "RUNNING", "EASY", skipReason = "ILLNESS", skipNote = " ОРВИ "))
        ).single()
        assertEquals("ILLNESS", plan.skipReason)
        assertEquals("ОРВИ", plan.skipNote)
        val unknown = plans.upsertAll(
            user,
            listOf(com.competra.data.requests.diary.PlannedSessionRequest(plan.id, "2026-12-03", "RUNNING", "EASY", skipReason = "VACATION"))
        ).single()
        assertEquals("OTHER", unknown.skipReason)
        val cleared = plans.upsertAll(
            user,
            listOf(com.competra.data.requests.diary.PlannedSessionRequest(plan.id, "2026-12-03", "RUNNING", "EASY", skipNote = "забыл"))
        ).single()
        assertNull(cleared.skipReason)
        assertNull(cleared.skipNote)
    }
}
