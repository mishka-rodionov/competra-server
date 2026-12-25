package com.competra.data.services

import com.competra.data.database.entity.ChipAssignments
import com.competra.data.database.entity.CompetitionRuns
import com.competra.data.database.entity.Distances
import com.competra.data.database.entity.OrienteeringParticipants
import com.competra.data.database.entity.OrienteeringResults
import com.competra.data.database.entity.ParticipantGroups
import com.competra.data.database.entity.RunGroupDistances
import com.competra.data.database.ioTransaction
import com.competra.data.exception.ForbiddenException
import com.competra.data.exception.UnprocessableEntityException
import com.competra.data.requests.orienteering.ChipAssignmentRequest
import com.competra.data.requests.orienteering.SaveCompetitionRunsRequest
import com.competra.data.response.orienteering.ChipAssignmentResponse
import com.competra.data.response.orienteering.CompetitionRunResponse
import com.competra.data.response.orienteering.CompetitionRunsResponse
import com.competra.data.response.orienteering.GroupRunStandingResponse
import com.competra.data.response.orienteering.RunGroupDistanceResponse
import com.competra.data.response.orienteering.RunStandingCellResponse
import com.competra.data.response.orienteering.RunStandingRowResponse
import com.competra.data.response.orienteering.RunStandingsResponse
import com.competra.domain.orienteering.ChipAssignmentState
import com.competra.domain.orienteering.ChipIssuedWhere
import com.competra.domain.orienteering.ChipReleaseReason
import com.competra.domain.orienteering.resolveChipAssignmentConflicts
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.isNotNull
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update

/**
 * Заходы соревнования, сетка «группа × заход → дистанция» и итог по заходам
 * (docs/specs/labyrinth.md в competra-android).
 */
class CompetitionRunService {

    /** Заходы (без удалённых) и сетка. Публично: нужны для результатов по заходам. */
    suspend fun getByCompetition(competitionId: String): CompetitionRunsResponse = ioTransaction {
        loadRuns(competitionId)
    }

    /**
     * Сохраняет заходы и сетку соревнования целиком: заходы из запроса — upsert, остальные помечаются
     * удалёнными (их результаты остаются, но в итог не идут); сетка заменяется. Места пересчитываются,
     * потому что смена дистанции захода может сменить формат.
     *
     * 422 — в сетке чужая группа, дистанция или заход не из запроса.
     */
    suspend fun save(req: SaveCompetitionRunsRequest, userId: String): CompetitionRunsResponse = ioTransaction {
        requireGroupEditAccess(req.competitionId, userId)
        val competitionId = req.competitionId
        val now = System.currentTimeMillis()

        val groupIds = ParticipantGroups.selectAll()
            .where { ParticipantGroups.competitionId eq competitionId }
            .map { it[ParticipantGroups.id] }
            .toSet()
        val distanceIds = Distances.selectAll()
            .where { Distances.competitionId eq competitionId }
            .map { it[Distances.id] }
            .toSet()
        val runIds = req.runs.map { it.id }.toSet()
        if (runIds.size != req.runs.size) throw UnprocessableEntityException("Повторяющийся id захода")
        req.groupDistances.forEach { cell ->
            if (cell.runId !in runIds) throw UnprocessableEntityException("Заход ${cell.runId} не найден в запросе")
            if (cell.groupId !in groupIds) throw UnprocessableEntityException("Группа ${cell.groupId} не принадлежит соревнованию")
            if (cell.distanceId !in distanceIds) throw UnprocessableEntityException("Дистанция ${cell.distanceId} не принадлежит соревнованию")
        }

        val existing = CompetitionRuns.selectAll()
            .where { CompetitionRuns.competitionId eq competitionId }
            .associateBy { it[CompetitionRuns.id] }
        req.runs.forEach { run ->
            val row = existing[run.id]
            if (row == null) {
                // id мог прийти от другого соревнования — такой заход не перезаписываем.
                val foreign = CompetitionRuns.selectAll().where { CompetitionRuns.id eq run.id }.singleOrNull()
                if (foreign != null) throw ForbiddenException("Заход принадлежит другому соревнованию")
                CompetitionRuns.insert {
                    it[id] = run.id
                    it[CompetitionRuns.competitionId] = competitionId
                    it[orderIndex] = run.orderIndex
                    it[title] = run.title.take(100)
                    it[counted] = run.counted
                    it[isDeleted] = false
                    it[updatedAt] = now
                }
            } else {
                CompetitionRuns.update({ CompetitionRuns.id eq run.id }) {
                    it[orderIndex] = run.orderIndex
                    it[title] = run.title.take(100)
                    it[counted] = run.counted
                    it[isDeleted] = false
                    it[updatedAt] = now
                }
            }
        }
        existing.keys.filter { it !in runIds }.forEach { removedId ->
            if (!existing.getValue(removedId)[CompetitionRuns.isDeleted]) {
                CompetitionRuns.update({ CompetitionRuns.id eq removedId }) {
                    it[isDeleted] = true
                    it[updatedAt] = now
                }
            }
        }

        @Suppress("DEPRECATION")
        RunGroupDistances.deleteWhere { RunGroupDistances.competitionId eq competitionId }
        req.groupDistances.distinctBy { it.runId to it.groupId }.forEach { cell ->
            RunGroupDistances.insert {
                it[runId] = cell.runId
                it[groupId] = cell.groupId
                it[distanceId] = cell.distanceId
                it[RunGroupDistances.competitionId] = competitionId
                it[updatedAt] = now
            }
        }

        ResultRanking.recalculateCompetition(competitionId)
        loadRuns(competitionId)
    }

    /**
     * Итог соревнования с заходами по группам ([RunTotals.totalsByGroup]); null — заходов нет.
     * Публично, как результаты.
     */
    suspend fun getStandings(competitionId: String): RunStandingsResponse? = ioTransaction {
        val totals = RunTotals.totalsByGroup(competitionId) ?: return@ioTransaction null
        val runs = RunTotals.activeRuns(competitionId)
        val runIds = runs.map { it[CompetitionRuns.id] }
        val grid = RunTotals.gridGroupRuns(competitionId)
        val participants = OrienteeringParticipants.selectAll()
            .where { OrienteeringParticipants.competitionId eq competitionId }
            .associateBy { it[OrienteeringParticipants.id] }
        val resultsByParticipantRun = OrienteeringResults.selectAll()
            .where { (OrienteeringResults.competitionId eq competitionId) and OrienteeringResults.runId.isNotNull() }
            .associateBy { it[OrienteeringResults.participantId] to it[OrienteeringResults.runId] }

        val groups = ParticipantGroups.selectAll()
            .where { ParticipantGroups.competitionId eq competitionId }
            .toList()
            .sortedWith(
                compareBy<ResultRow> { participantGroupSortPriority(it[ParticipantGroups.title], it[ParticipantGroups.gender]) }
                    .thenBy(nullsLast()) { extractAgeFromTitle(it[ParticipantGroups.title]) }
            )
            .mapNotNull { group ->
                val groupId = group[ParticipantGroups.id]
                val groupRunIds = runIds.filter { it in grid[groupId].orEmpty() }
                val rows = totals[groupId].orEmpty().mapNotNull { total ->
                    val participant = participants[total.participantId] ?: return@mapNotNull null
                    RunStandingRowResponse(
                        participantId = total.participantId,
                        firstName = participant[OrienteeringParticipants.firstName],
                        lastName = participant[OrienteeringParticipants.lastName],
                        commandName = participant[OrienteeringParticipants.commandName],
                        isOutOfCompetition = participant[OrienteeringParticipants.isOutOfCompetition],
                        status = total.status,
                        totalSeconds = total.totalSeconds,
                        rank = total.rank,
                        runs = groupRunIds.map { runId ->
                            val result = resultsByParticipantRun[total.participantId to runId]
                            RunStandingCellResponse(
                                runId = runId,
                                status = result?.get(OrienteeringResults.status),
                                totalTime = result?.get(OrienteeringResults.totalTime),
                                penaltyTime = result?.get(OrienteeringResults.penaltyTime) ?: 0L,
                                rank = result?.get(OrienteeringResults.rank)
                            )
                        }
                    )
                }
                if (rows.isEmpty() && groupRunIds.isEmpty()) return@mapNotNull null
                GroupRunStandingResponse(groupId, group[ParticipantGroups.title], groupRunIds, rows)
            }
        RunStandingsResponse(competitionId, runs.map { it.toRunResponse() }, groups)
    }

    private fun loadRuns(competitionId: String): CompetitionRunsResponse {
        val runs = RunTotals.activeRuns(competitionId)
        val runIds = runs.map { it[CompetitionRuns.id] }.toSet()
        val grid = RunGroupDistances.selectAll()
            .where { RunGroupDistances.competitionId eq competitionId }
            .filter { it[RunGroupDistances.runId] in runIds }
            .map {
                RunGroupDistanceResponse(
                    runId = it[RunGroupDistances.runId],
                    groupId = it[RunGroupDistances.groupId],
                    distanceId = it[RunGroupDistances.distanceId]
                )
            }
        return CompetitionRunsResponse(competitionId, runs.map { it.toRunResponse() }, grid)
    }

    private fun ResultRow.toRunResponse() = CompetitionRunResponse(
        id = this[CompetitionRuns.id],
        competitionId = this[CompetitionRuns.competitionId],
        orderIndex = this[CompetitionRuns.orderIndex],
        title = this[CompetitionRuns.title],
        counted = this[CompetitionRuns.counted],
        updatedAt = this[CompetitionRuns.updatedAt]
    )
}

/**
 * Привязки чипов к участникам (docs/specs/chip-reuse.md). Выдача — только Android (NFC),
 * веб привязки не читает.
 */
class ChipAssignmentService {

    /** Все привязки соревнования (с закрытыми — для разбора повторных считываний), без удалённых. */
    suspend fun getByCompetition(competitionId: String, userId: String): List<ChipAssignmentResponse> = ioTransaction {
        requireResultEditAccess(competitionId, userId)
        loadAll(competitionId)
    }

    /**
     * Upsert привязок пачкой. Закрытие необратимо: если на сервере привязка уже закрыта, а клиент
     * присылает её активной (старый снимок), остаётся закрытой. После сохранения восстанавливаются
     * инварианты ([resolveChipAssignmentConflicts]).
     *
     * @return все привязки затронутых соревнований — клиент принимает их как серверную версию.
     */
    suspend fun upsertAll(requests: List<ChipAssignmentRequest>, userId: String): List<ChipAssignmentResponse> = ioTransaction {
        val now = System.currentTimeMillis()
        val competitionIds = requests.map { it.competitionId }.distinct()
        competitionIds.forEach { requireResultEditAccess(it, userId) }

        requests.forEach { req ->
            val existing = ChipAssignments.selectAll().where { ChipAssignments.id eq req.id }.singleOrNull()
            if (existing != null && existing[ChipAssignments.competitionId] != req.competitionId) {
                throw ForbiddenException("Привязка чипа принадлежит другому соревнованию")
            }
            val issuedWhere = ChipIssuedWhere.fromString(req.issuedWhere).name
            val requestedReason = ChipReleaseReason.fromStringOrNull(req.releaseReason)?.name
            if (existing == null) {
                ChipAssignments.insert {
                    it[id] = req.id
                    it[competitionId] = req.competitionId
                    it[chipNumber] = req.chipNumber
                    it[participantId] = req.participantId
                    it[runId] = req.runId
                    it[issuedAt] = req.issuedAt
                    it[ChipAssignments.issuedWhere] = issuedWhere
                    it[releasedAt] = req.releasedAt
                    it[releaseReason] = if (req.releasedAt != null) requestedReason ?: ChipReleaseReason.MANUAL.name else null
                    it[resultId] = req.resultId
                    it[isDeleted] = req.isDeleted
                    it[updatedAt] = now
                }
            } else {
                val serverReleasedAt = existing[ChipAssignments.releasedAt]
                ChipAssignments.update({ ChipAssignments.id eq req.id }) {
                    it[chipNumber] = req.chipNumber
                    it[participantId] = req.participantId
                    it[runId] = req.runId
                    it[issuedAt] = req.issuedAt
                    it[ChipAssignments.issuedWhere] = issuedWhere
                    if (serverReleasedAt == null && req.releasedAt != null) {
                        it[releasedAt] = req.releasedAt
                        it[releaseReason] = requestedReason ?: ChipReleaseReason.MANUAL.name
                    }
                    req.resultId?.let { result -> it[resultId] = result }
                    it[isDeleted] = existing[ChipAssignments.isDeleted] || req.isDeleted
                    it[updatedAt] = now
                }
            }
        }

        competitionIds.forEach { competitionId ->
            val states = ChipAssignments.selectAll()
                .where { (ChipAssignments.competitionId eq competitionId) and (ChipAssignments.isDeleted eq false) }
                .map {
                    ChipAssignmentState(
                        id = it[ChipAssignments.id],
                        chipNumber = it[ChipAssignments.chipNumber],
                        participantId = it[ChipAssignments.participantId],
                        runId = it[ChipAssignments.runId],
                        issuedAt = it[ChipAssignments.issuedAt],
                        releasedAt = it[ChipAssignments.releasedAt],
                        releaseReason = it[ChipAssignments.releaseReason]
                    )
                }
            resolveChipAssignmentConflicts(states).forEach { changed ->
                ChipAssignments.update({ ChipAssignments.id eq changed.id }) {
                    it[releasedAt] = changed.releasedAt
                    it[releaseReason] = changed.releaseReason
                    it[updatedAt] = now
                }
            }
        }
        competitionIds.flatMap { loadAll(it) }
    }

    private fun loadAll(competitionId: String): List<ChipAssignmentResponse> = ChipAssignments.selectAll()
        .where { (ChipAssignments.competitionId eq competitionId) and (ChipAssignments.isDeleted eq false) }
        .orderBy(ChipAssignments.issuedAt)
        .map {
            ChipAssignmentResponse(
                id = it[ChipAssignments.id],
                competitionId = it[ChipAssignments.competitionId],
                chipNumber = it[ChipAssignments.chipNumber],
                participantId = it[ChipAssignments.participantId],
                runId = it[ChipAssignments.runId],
                issuedAt = it[ChipAssignments.issuedAt],
                issuedWhere = it[ChipAssignments.issuedWhere],
                releasedAt = it[ChipAssignments.releasedAt],
                releaseReason = it[ChipAssignments.releaseReason],
                resultId = it[ChipAssignments.resultId],
                isDeleted = it[ChipAssignments.isDeleted],
                updatedAt = it[ChipAssignments.updatedAt]
            )
        }
}
