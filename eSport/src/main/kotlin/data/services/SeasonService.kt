package com.competra.data.services

import com.competra.data.database.entity.diary.Seasons
import com.competra.data.database.entity.diary.TrainingBlocks
import com.competra.data.database.ioTransaction
import com.competra.data.requests.diary.SeasonRequest
import com.competra.data.requests.diary.TrainingBlockRequest
import com.competra.data.response.diary.SeasonResponse
import com.competra.data.response.diary.TrainingBlockResponse
import com.competra.domain.diary.SeasonPlan
import io.ktor.server.plugins.BadRequestException
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.SortOrder
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.lessEq
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update

/**
 * Сезоны и блоки плана (спека `training-plan-stages-3-4.md`, этап 3а). Как плановые — без конфликт-резолвинга
 * (last-write-wins), удаление мягкое и побеждает: правка удалённой записи её не восстанавливает.
 */
class SeasonService {

    /** Сохраняет сезоны; ответ — в том же порядке. Неверные даты или пустое название — 400. */
    suspend fun upsertSeasons(userId: String, requests: List<SeasonRequest>): List<SeasonResponse> = ioTransaction {
        val now = System.currentTimeMillis()
        requests.map { req ->
            val title = SeasonPlan.textOf(req.title, SeasonPlan.MAX_TITLE_LENGTH) ?: throw BadRequestException("title is required")
            val (start, end) = SeasonPlan.seasonDatesOf(req.startDate, req.endDate)
                ?: throw BadRequestException("startDate/endDate must be YYYY-MM-DD, start ≤ end, at most two years")
            val goal = SeasonPlan.textOf(req.goal, SeasonPlan.MAX_GOAL_LENGTH)
            val existing = req.seasonId?.let { id ->
                Seasons.selectAll().where { (Seasons.id eq id) and (Seasons.userId eq userId) }.singleOrNull()
            }
            if (existing != null && existing[Seasons.isDeleted]) return@map existing.toSeasonResponse()
            val id = if (existing != null) {
                Seasons.update({ Seasons.id eq existing[Seasons.id] }) {
                    it[Seasons.title] = title
                    it[startDate] = start
                    it[endDate] = end
                    it[Seasons.goal] = goal
                    it[updatedAt] = now
                }
                existing[Seasons.id]
            } else {
                Seasons.insert {
                    it[Seasons.userId] = userId
                    it[authorUserId] = userId
                    it[Seasons.title] = title
                    it[startDate] = start
                    it[endDate] = end
                    it[Seasons.goal] = goal
                    it[updatedAt] = now
                } get Seasons.id
            }
            Seasons.selectAll().where { Seasons.id eq id }.single().toSeasonResponse()
        }
    }

    /** Сезоны пользователя, **включая удалённые** — для синка. */
    suspend fun getSeasons(userId: String): List<SeasonResponse> = ioTransaction {
        Seasons.selectAll().where { Seasons.userId eq userId }
            .orderBy(Seasons.startDate to SortOrder.ASC)
            .map { it.toSeasonResponse() }
    }

    /** Мягко удаляет сезон; его блоки остаются вне сезона (ссылка обнуляется). */
    suspend fun deleteSeason(id: Long, userId: String): Boolean = ioTransaction {
        val now = System.currentTimeMillis()
        val updated = Seasons.update({ (Seasons.id eq id) and (Seasons.userId eq userId) }) {
            it[isDeleted] = true
            it[updatedAt] = now
        }
        if (updated > 0) {
            TrainingBlocks.update({ (TrainingBlocks.seasonId eq id) and (TrainingBlocks.userId eq userId) }) {
                it[seasonId] = null
                it[updatedAt] = now
            }
        }
        updated > 0
    }

    /** Сохраняет блоки; ответ — в том же порядке. Даты приводятся к целым неделям; > 8 недель, неверная фаза — 400. */
    suspend fun upsertBlocks(userId: String, requests: List<TrainingBlockRequest>): List<TrainingBlockResponse> = ioTransaction {
        val now = System.currentTimeMillis()
        requests.map { req ->
            val weeks = SeasonPlan.blockWeeksOf(req.startDate, req.endDate)
                ?: throw BadRequestException("startDate/endDate must be YYYY-MM-DD, 1–8 weeks")
            val phase = SeasonPlan.phaseOf(req.phase) ?: throw BadRequestException("unknown phase")
            val seasonId = req.seasonId?.takeIf { id ->
                !Seasons.selectAll().where { (Seasons.id eq id) and (Seasons.userId eq userId) and (Seasons.isDeleted eq false) }.empty()
            }
            val existing = req.trainingBlockId?.let { id ->
                TrainingBlocks.selectAll().where { (TrainingBlocks.id eq id) and (TrainingBlocks.userId eq userId) }.singleOrNull()
            }
            if (existing != null && existing[TrainingBlocks.isDeleted]) return@map existing.toBlockResponse()
            val zoneShare = SeasonPlan.zoneShareToJson(SeasonPlan.zoneShareOf(req.targetZoneShare))
            val id = if (existing != null) {
                TrainingBlocks.update({ TrainingBlocks.id eq existing[TrainingBlocks.id] }) {
                    it[TrainingBlocks.seasonId] = seasonId
                    it[startDate] = weeks.startDate
                    it[endDate] = weeks.endDate
                    it[TrainingBlocks.phase] = phase.name
                    it[title] = SeasonPlan.textOf(req.title, SeasonPlan.MAX_TITLE_LENGTH)
                    it[targetWeeklyDurationSeconds] = SeasonPlan.targetWeeklyDurationOf(req.targetWeeklyDurationSeconds)
                    it[targetZoneShare] = zoneShare
                    it[notes] = SeasonPlan.textOf(req.notes, SeasonPlan.MAX_NOTES_LENGTH)
                    it[updatedAt] = now
                }
                existing[TrainingBlocks.id]
            } else {
                TrainingBlocks.insert {
                    it[TrainingBlocks.userId] = userId
                    it[authorUserId] = userId
                    it[TrainingBlocks.seasonId] = seasonId
                    it[startDate] = weeks.startDate
                    it[endDate] = weeks.endDate
                    it[TrainingBlocks.phase] = phase.name
                    it[title] = SeasonPlan.textOf(req.title, SeasonPlan.MAX_TITLE_LENGTH)
                    it[targetWeeklyDurationSeconds] = SeasonPlan.targetWeeklyDurationOf(req.targetWeeklyDurationSeconds)
                    it[targetZoneShare] = zoneShare
                    it[notes] = SeasonPlan.textOf(req.notes, SeasonPlan.MAX_NOTES_LENGTH)
                    it[updatedAt] = now
                } get TrainingBlocks.id
            }
            TrainingBlocks.selectAll().where { TrainingBlocks.id eq id }.single().toBlockResponse()
        }
    }

    /**
     * Блоки пользователя, **включая удалённые**. [from] / [to] (`YYYY-MM-DD`, необязательны) — блоки, пересекающие
     * отрезок.
     */
    suspend fun getBlocks(userId: String, from: String?, to: String?): List<TrainingBlockResponse> = ioTransaction {
        TrainingBlocks.selectAll()
            .where {
                var condition = TrainingBlocks.userId eq userId
                if (from != null) condition = condition and (TrainingBlocks.endDate greaterEq from)
                if (to != null) condition = condition and (TrainingBlocks.startDate lessEq to)
                condition
            }
            .orderBy(TrainingBlocks.startDate to SortOrder.ASC)
            .map { it.toBlockResponse() }
    }

    /** Мягко удаляет блок. */
    suspend fun deleteBlock(id: Long, userId: String): Boolean = ioTransaction {
        TrainingBlocks.update({ (TrainingBlocks.id eq id) and (TrainingBlocks.userId eq userId) }) {
            it[isDeleted] = true
            it[updatedAt] = System.currentTimeMillis()
        } > 0
    }

    private fun ResultRow.toSeasonResponse() = SeasonResponse(
        id = this[Seasons.id],
        title = this[Seasons.title],
        startDate = this[Seasons.startDate],
        endDate = this[Seasons.endDate],
        goal = this[Seasons.goal],
        isDeleted = this[Seasons.isDeleted],
        updatedAt = this[Seasons.updatedAt]
    )

    private fun ResultRow.toBlockResponse() = TrainingBlockResponse(
        id = this[TrainingBlocks.id],
        seasonId = this[TrainingBlocks.seasonId],
        startDate = this[TrainingBlocks.startDate],
        endDate = this[TrainingBlocks.endDate],
        phase = this[TrainingBlocks.phase],
        title = this[TrainingBlocks.title],
        targetWeeklyDurationSeconds = this[TrainingBlocks.targetWeeklyDurationSeconds],
        targetZoneShare = SeasonPlan.zoneShareFromJson(this[TrainingBlocks.targetZoneShare]),
        notes = this[TrainingBlocks.notes],
        isDeleted = this[TrainingBlocks.isDeleted],
        updatedAt = this[TrainingBlocks.updatedAt]
    )
}
