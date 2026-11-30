package com.competra.data.services

import com.competra.data.database.entity.Distances
import com.competra.data.database.entity.OrienteeringCompetitions
import com.competra.data.database.entity.OrienteeringParticipants
import com.competra.data.database.entity.OrienteeringResults
import com.competra.data.database.entity.ParticipantGroups
import com.competra.domain.diary.RaceResultSummary
import com.competra.domain.orienteering.effectiveCourseFormat
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.selectAll

/** Итог участника вместе с дистанцией группы — для тренировки-старта и `GET /diary/race-results`. */
internal data class RaceEntry(
    val summary: RaceResultSummary,
    val result: ResultRow?,
    val distanceId: Long?,
    val distanceMeters: Int?,
    val climbMeters: Int?
)

/** Чтение результата участника для дневника (этап 3в). Вызывается внутри открытой транзакции. */
internal object RaceResults {

    /** Итог участника: место из числа получивших место, время, отставание от победителя группы, дистанция. */
    fun entryOf(participant: ResultRow): RaceEntry {
        val participantId = participant[OrienteeringParticipants.id]
        val competitionId = participant[OrienteeringParticipants.competitionId]
        val result = OrienteeringResults.selectAll()
            .where { OrienteeringResults.participantId eq participantId }
            .maxByOrNull { it[OrienteeringResults.updatedAt] }
        val groupId = result?.get(OrienteeringResults.groupId) ?: participant[OrienteeringParticipants.groupId]
        val group = ParticipantGroups.selectAll().where { ParticipantGroups.id eq groupId }.singleOrNull()
        val distance = group?.get(ParticipantGroups.distanceId)?.let { id ->
            Distances.selectAll().where { Distances.id eq id }.singleOrNull()
        }
        val orient = OrienteeringCompetitions.selectAll().where { OrienteeringCompetitions.id eq competitionId }.singleOrNull()
        val byScore = effectiveCourseFormat(
            distanceDirection = distance?.get(Distances.direction),
            distanceByChoiceMode = distance?.get(Distances.byChoiceMode),
            competitionDirection = orient?.get(OrienteeringCompetitions.direction),
            competitionByChoiceMode = orient?.get(OrienteeringCompetitions.byChoiceMode)
        ).ranksByScore

        val groupResults = OrienteeringResults.selectAll()
            .where { (OrienteeringResults.competitionId eq competitionId) and (OrienteeringResults.groupId eq groupId) }
            .toList()
        val ranked = groupResults.filter { it[OrienteeringResults.rank] != null }
        fun timeWithPenalty(row: ResultRow): Long? =
            row[OrienteeringResults.totalTime]?.let { it + row[OrienteeringResults.penaltyTime] }
        val leaderTime = ranked.filter { it[OrienteeringResults.rank] == 1 }.mapNotNull(::timeWithPenalty).minOrNull()
        val myRank = result?.get(OrienteeringResults.rank)
        val gap = if (!byScore && myRank != null && leaderTime != null) result.let(::timeWithPenalty)?.minus(leaderTime) else null

        val summary = RaceResultSummary(
            status = result?.get(OrienteeringResults.status),
            rank = myRank,
            rankedCount = ranked.size,
            totalTimeSeconds = result?.get(OrienteeringResults.totalTime),
            penaltySeconds = result?.get(OrienteeringResults.penaltyTime) ?: 0L,
            gapSeconds = gap,
            totalScore = result?.get(OrienteeringResults.totalScore),
            ranksByScore = byScore,
            isOutOfCompetition = participant[OrienteeringParticipants.isOutOfCompetition],
            groupName = group?.get(ParticipantGroups.title) ?: participant[OrienteeringParticipants.groupName]
        )
        return RaceEntry(
            summary = summary,
            result = result,
            distanceId = distance?.get(Distances.id),
            distanceMeters = distance?.get(Distances.lengthMeters)?.takeIf { it > 0 },
            climbMeters = distance?.get(Distances.climbMeters)?.takeIf { it > 0 }
        )
    }
}
