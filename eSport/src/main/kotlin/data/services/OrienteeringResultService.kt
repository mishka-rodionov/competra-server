package com.competra.data.services

import com.competra.data.database.entity.OrienteeringResults
import com.competra.data.database.entity.SplitTimes
import com.competra.data.events.ResultEventPublisher
import com.competra.data.events.ResultSavedEvent
import com.competra.data.exception.ConflictException
import com.competra.data.exception.ForbiddenException
import com.competra.data.requests.orienteering.OrienteeringResultRequest
import com.competra.data.response.orienteering.OrienteeringResultResponse
import com.competra.data.response.orienteering.SplitTimeResponse
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import com.competra.data.database.ioTransaction
import org.jetbrains.exposed.v1.jdbc.update

/**
 * Результаты участников.
 *
 * @param eventPublisher Публикация `result.saved` после сохранения (для онлайн-трекинга);
 *   `null` — события не публикуются. Публикация идёт после коммита и не может сорвать сохранение.
 */
class OrienteeringResultService(
    private val eventPublisher: ResultEventPublisher? = null,
    private val raceTrackAttacher: RaceTrackAttacher? = null
) {

    suspend fun upsert(req: OrienteeringResultRequest, callerUserId: String): OrienteeringResultResponse {
        val (response, raceWorkouts) = dbQuery {
            upsertSingle(req, callerUserId)
            ResultRanking.recalculateGroup(req.competitionId, req.groupId)
            // Тренировки-старты дневника: смена результата сдвигает места всей группы (этап 3в).
            val raceWorkouts = DiaryRaceWorkouts.syncGroups(req.competitionId, listOf(req.groupId), System.currentTimeMillis())
            loadResponse(req.id) to raceWorkouts
        }
        publishSaved(listOf(req))
        raceTrackAttacher?.attachLater(raceWorkouts)
        return response
    }

    /**
     * Batch-upsert с одним пересчётом мест на каждую уникальную пару (competitionId, groupId).
     */
    suspend fun upsertAll(requests: List<OrienteeringResultRequest>, callerUserId: String): List<OrienteeringResultResponse> {
        if (requests.isEmpty()) return emptyList()
        val (responses, raceWorkouts) = dbQuery {
            requests.forEach { upsertSingle(it, callerUserId) }
            val groups = requests.map { it.competitionId to it.groupId }.distinct()
            groups.forEach { (competitionId, groupId) -> ResultRanking.recalculateGroup(competitionId, groupId) }
            val now = System.currentTimeMillis()
            val raceWorkouts = groups.groupBy({ it.first }, { it.second })
                .flatMap { (competitionId, groupIds) -> DiaryRaceWorkouts.syncGroups(competitionId, groupIds, now) }
            requests.map { loadResponse(it.id) } to raceWorkouts
        }
        publishSaved(requests)
        raceTrackAttacher?.attachLater(raceWorkouts)
        return responses
    }

    /** Сообщает трекингу о сохранённых результатах (после коммита транзакции, без ожидания). */
    private fun publishSaved(requests: List<OrienteeringResultRequest>) {
        val publisher = eventPublisher ?: return
        val now = System.currentTimeMillis()
        publisher.publishResultsSaved(
            requests.map {
                ResultSavedEvent(
                    competitionId = it.competitionId,
                    participantId = it.participantId,
                    resultStatus = it.status,
                    finishTime = it.finishTime,
                    savedAt = now
                )
            }
        )
    }

    suspend fun deleteById(id: String, callerUserId: String): Boolean = dbQuery {
        val existing = OrienteeringResults.selectAll().where { OrienteeringResults.id eq id }.singleOrNull()
            ?: return@dbQuery false
        requireResultEditAccess(existing[OrienteeringResults.competitionId], callerUserId)
        @Suppress("DEPRECATION")
        SplitTimes.deleteWhere { resultId eq id }
        @Suppress("DEPRECATION")
        val deleted = OrienteeringResults.deleteWhere { OrienteeringResults.id eq id } > 0
        // Тренировка-старт остаётся, заметка — «Нет результата».
        DiaryRaceWorkouts.syncGroups(existing[OrienteeringResults.competitionId], listOf(existing[OrienteeringResults.groupId]), System.currentTimeMillis())
        deleted
    }

    private fun upsertSingle(req: OrienteeringResultRequest, callerUserId: String) {
        val now = System.currentTimeMillis()
        val existing = OrienteeringResults.selectAll()
            .where { OrienteeringResults.id eq req.id }
            .singleOrNull()

        val serverTs = existing?.get(OrienteeringResults.updatedAt) ?: 0L
        if (existing != null && req.serverUpdatedAt != null && req.serverUpdatedAt > 0L &&
            req.serverUpdatedAt < serverTs
        ) {
            val splits = SplitTimes.selectAll()
                .where { SplitTimes.resultId eq req.id }
                .orderBy(SplitTimes.timestamp)
                .map { com.competra.data.response.orienteering.SplitTimeResponse(
                    it[SplitTimes.controlPoint],
                    it[SplitTimes.timestamp]
                ) }
            throw ConflictException(existing.toResponse(splits), req.serverUpdatedAt, serverTs)
        }

        if (existing != null && existing[OrienteeringResults.competitionId] != req.competitionId) {
            throw ForbiddenException("Результат принадлежит другому соревнованию")
        }
        requireResultEditAccess(req.competitionId, callerUserId)

        if (req.runId != null) {
            // Уникальность (participant_id, run_id): новый результат того же участника в том же заходе
            // (другое устройство, повторное считывание) заменяет прежний — побеждает последний.
            OrienteeringResults.selectAll()
                .where {
                    // Права проверены только на req.competitionId: результат чужого соревнования не удаляем.
                    (OrienteeringResults.competitionId eq req.competitionId) and
                    (OrienteeringResults.participantId eq req.participantId) and
                    (OrienteeringResults.runId eq req.runId)
                }
                .map { it[OrienteeringResults.id] }
                .filter { it != req.id }
                .forEach { staleId ->
                    @Suppress("DEPRECATION")
                    SplitTimes.deleteWhere { resultId eq staleId }
                    @Suppress("DEPRECATION")
                    OrienteeringResults.deleteWhere { OrienteeringResults.id eq staleId }
                }
        }

        if (existing == null) {
            OrienteeringResults.insert {
                it[id] = req.id
                it[competitionId] = req.competitionId
                it[groupId] = req.groupId
                it[participantId] = req.participantId
                it[startTime] = req.startTime
                it[finishTime] = req.finishTime
                it[totalTime] = req.totalTime
                it[rank] = req.rank
                it[status] = req.status
                it[penaltyTime] = req.penaltyTime
                it[totalScore] = req.totalScore
                it[scorePenalty] = req.scorePenalty
                it[isEditable] = req.isEditable
                it[isEdited] = req.isEdited
                it[isStatusManual] = req.isStatusManual ?: false
                it[readAt] = req.readAt
                it[runId] = req.runId
                it[chipNumber] = req.chipNumber
                it[chipClearTime] = req.chipClearTime
                it[updatedAt] = now
            }
        } else {
            OrienteeringResults.update({ OrienteeringResults.id eq req.id }) {
                it[competitionId] = req.competitionId
                it[groupId] = req.groupId
                it[participantId] = req.participantId
                it[startTime] = req.startTime
                it[finishTime] = req.finishTime
                it[totalTime] = req.totalTime
                it[rank] = req.rank
                it[status] = req.status
                it[penaltyTime] = req.penaltyTime
                it[totalScore] = req.totalScore
                it[scorePenalty] = req.scorePenalty
                it[isEditable] = req.isEditable
                it[isEdited] = req.isEdited
                // Старые клиенты и веб эти поля не присылают — сохраняем текущие значения.
                req.isStatusManual?.let { manual -> it[isStatusManual] = manual }
                req.readAt?.let { read -> it[readAt] = read }
                // Заход меняется только у клиентов, которые о нём знают; веб присылает runId всегда.
                req.runId?.let { run -> it[runId] = run }
                req.chipNumber?.let { chip -> it[chipNumber] = chip }
                req.chipClearTime?.let { clear -> it[chipClearTime] = clear }
                it[updatedAt] = now
            }
        }

        @Suppress("DEPRECATION")
        SplitTimes.deleteWhere { resultId eq req.id }
        req.splits?.forEach { split ->
            SplitTimes.insert {
                it[resultId] = req.id
                it[controlPoint] = split.controlPoint
                it[timestamp] = split.timestamp
                it[updatedAt] = now
            }
        }
    }

    private fun loadResponse(resultId: String): OrienteeringResultResponse {
        val row = OrienteeringResults.selectAll().where { OrienteeringResults.id eq resultId }.single()
        val splits = SplitTimes.selectAll()
            .where { SplitTimes.resultId eq resultId }
            .orderBy(SplitTimes.timestamp)
            .map { SplitTimeResponse(it[SplitTimes.controlPoint], it[SplitTimes.timestamp]) }
        return row.toResponse(splits)
    }

    suspend fun getByCompetition(competitionId: String): List<OrienteeringResultResponse> = dbQuery {
        OrienteeringResults.selectAll()
            .where { OrienteeringResults.competitionId eq competitionId }
            .map { row ->
                val splits = SplitTimes.selectAll()
                    .where { SplitTimes.resultId eq row[OrienteeringResults.id] }
                    .orderBy(SplitTimes.timestamp)
                    .map { SplitTimeResponse(it[SplitTimes.controlPoint], it[SplitTimes.timestamp]) }
                row.toResponse(splits)
            }
    }

    private fun ResultRow.toResponse(splits: List<SplitTimeResponse>) = OrienteeringResultResponse(
        id = this[OrienteeringResults.id],
        competitionId = this[OrienteeringResults.competitionId],
        groupId = this[OrienteeringResults.groupId],
        participantId = this[OrienteeringResults.participantId],
        startTime = this[OrienteeringResults.startTime],
        finishTime = this[OrienteeringResults.finishTime],
        totalTime = this[OrienteeringResults.totalTime],
        rank = this[OrienteeringResults.rank],
        status = this[OrienteeringResults.status],
        penaltyTime = this[OrienteeringResults.penaltyTime],
        totalScore = this[OrienteeringResults.totalScore],
        scorePenalty = this[OrienteeringResults.scorePenalty],
        splits = splits,
        isEditable = this[OrienteeringResults.isEditable],
        isEdited = this[OrienteeringResults.isEdited],
        isStatusManual = this[OrienteeringResults.isStatusManual],
        readAt = this[OrienteeringResults.readAt],
        runId = this[OrienteeringResults.runId],
        chipNumber = this[OrienteeringResults.chipNumber],
        chipClearTime = this[OrienteeringResults.chipClearTime],
        updatedAt = this[OrienteeringResults.updatedAt]
    )

    private suspend fun <T> dbQuery(block: suspend () -> T): T =
        ioTransaction { block() }
}
