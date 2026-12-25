package com.competra.data.services

import com.competra.data.database.entity.CompetitionRuns
import com.competra.data.database.entity.OrienteeringParticipants
import com.competra.data.database.entity.OrienteeringResults
import com.competra.data.database.entity.ParticipantGroups
import com.competra.data.database.entity.RunGroupDistances
import com.competra.domain.orienteering.RunResultEntry
import com.competra.domain.orienteering.RunTotal
import com.competra.domain.orienteering.computeRunTotals
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.isNotNull
import org.jetbrains.exposed.v1.jdbc.selectAll

/**
 * Чтение заходов и итога соревнования с заходами (docs/specs/labyrinth.md) для потребителей итога:
 * командного зачёта, рейтинга, дневника, публичного итога. Сама логика — чистая [computeRunTotals].
 *
 * Все функции вызываются внутри уже открытой транзакции.
 */
internal object RunTotals {

    /** Неудалённые заходы соревнования по порядку. */
    fun activeRuns(competitionId: String): List<ResultRow> = CompetitionRuns.selectAll()
        .where { (CompetitionRuns.competitionId eq competitionId) and (CompetitionRuns.isDeleted eq false) }
        .sortedBy { it[CompetitionRuns.orderIndex] }

    /** true — у соревнования есть заходы: результаты на заход, итог вычисляется. */
    fun hasRuns(competitionId: String): Boolean = activeRuns(competitionId).isNotEmpty()

    /** Группы, у которых в сетке есть хоть одна существующая дистанция. */
    fun groupsWithRunDistances(competitionId: String, distanceIds: Set<Long>): Set<Long> {
        val runIds = activeRuns(competitionId).map { it[CompetitionRuns.id] }.toSet()
        return RunGroupDistances.selectAll()
            .where { RunGroupDistances.competitionId eq competitionId }
            .filter { it[RunGroupDistances.runId] in runIds && it[RunGroupDistances.distanceId] in distanceIds }
            .map { it[RunGroupDistances.groupId] }
            .toSet()
    }

    /** Дистанция группы в заходе; null — группа в этом заходе не бежит. */
    fun runDistanceId(runId: String, groupId: Long): Long? = RunGroupDistances.selectAll()
        .where { (RunGroupDistances.runId eq runId) and (RunGroupDistances.groupId eq groupId) }
        .singleOrNull()
        ?.get(RunGroupDistances.distanceId)

    /** Зачётные заходы, в которых бежит группа, по порядку. */
    fun countedRunIdsOfGroup(runs: List<ResultRow>, gridGroupRuns: Map<Long, Set<String>>, groupId: Long): List<String> {
        val groupRuns = gridGroupRuns[groupId].orEmpty()
        return runs.filter { it[CompetitionRuns.counted] && it[CompetitionRuns.id] in groupRuns }
            .map { it[CompetitionRuns.id] }
    }

    /** Сетка соревнования: группа → заходы, где у неё есть дистанция. */
    fun gridGroupRuns(competitionId: String): Map<Long, Set<String>> = RunGroupDistances.selectAll()
        .where { RunGroupDistances.competitionId eq competitionId }
        .groupBy({ it[RunGroupDistances.groupId] }, { it[RunGroupDistances.runId] })
        .mapValues { it.value.toSet() }

    /**
     * Итог по группам соревнования: groupId → итоги участников ([computeRunTotals]).
     * null — у соревнования нет заходов (классика: итог = результат).
     */
    fun totalsByGroup(competitionId: String): Map<Long, List<RunTotal>>? {
        val runs = activeRuns(competitionId)
        if (runs.isEmpty()) return null
        val runIds = runs.map { it[CompetitionRuns.id] }.toSet()
        val grid = gridGroupRuns(competitionId)
        val participants = OrienteeringParticipants.selectAll()
            .where { OrienteeringParticipants.competitionId eq competitionId }
            .toList()
        val outOfCompetition = participants
            .filter { it[OrienteeringParticipants.isOutOfCompetition] }
            .map { it[OrienteeringParticipants.id] }
            .toSet()
        val results = OrienteeringResults.selectAll()
            .where { (OrienteeringResults.competitionId eq competitionId) and OrienteeringResults.runId.isNotNull() }
            .filter { it[OrienteeringResults.runId] in runIds }
        val resultsByGroup = results.groupBy { it[OrienteeringResults.groupId] }
        val participantsByGroup = participants.groupBy { it[OrienteeringParticipants.groupId] }
        val groupIds = ParticipantGroups.selectAll()
            .where { ParticipantGroups.competitionId eq competitionId }
            .map { it[ParticipantGroups.id] }

        return groupIds.associateWith { groupId ->
            computeRunTotals(
                countedRunIds = countedRunIdsOfGroup(runs, grid, groupId),
                participantIds = participantsByGroup[groupId].orEmpty().map { it[OrienteeringParticipants.id] },
                results = resultsByGroup[groupId].orEmpty().map { it.toRunResultEntry() },
                outOfCompetition = outOfCompetition
            )
        }
    }

    /** Итог участника; null — у соревнования нет заходов. */
    fun totalOf(competitionId: String, participantId: String): RunTotal? =
        totalsByGroup(competitionId)?.values?.asSequence()?.flatten()?.firstOrNull { it.participantId == participantId }

    fun ResultRow.toRunResultEntry() = RunResultEntry(
        participantId = this[OrienteeringResults.participantId],
        runId = this[OrienteeringResults.runId]!!,
        status = this[OrienteeringResults.status],
        totalTime = this[OrienteeringResults.totalTime],
        penaltyTime = this[OrienteeringResults.penaltyTime]
    )
}
