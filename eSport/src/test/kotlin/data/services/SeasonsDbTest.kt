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
