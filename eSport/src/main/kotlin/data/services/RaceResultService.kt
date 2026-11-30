package com.competra.data.services

import com.competra.data.database.entity.Competitions
import com.competra.data.database.entity.OrienteeringParticipants
import com.competra.data.database.ioTransaction
import com.competra.data.response.diary.RaceResultResponse
import com.competra.domain.diary.RaceDiary
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.selectAll

/** Результаты пользователя по соревнованиям для дневника (`GET /diary/race-results`, этап 3в). Только свои. */
class RaceResultService(private val webBaseUrl: String = "https://competra.ru") {

    /** Опубликованные результаты [userId] со днём старта в [from]…[to] (`YYYY-MM-DD`, включительно, необязательны). */
    suspend fun getByUser(userId: String, from: String?, to: String?): List<RaceResultResponse> = ioTransaction {
        OrienteeringParticipants.join(Competitions, org.jetbrains.exposed.v1.core.JoinType.INNER,
            OrienteeringParticipants.competitionId, Competitions.id)
            .selectAll()
            .where { (OrienteeringParticipants.userId eq userId) and (Competitions.resultsStatus inList PUBLISHED) }
            .mapNotNull { row ->
                val date = RaceDiary.dayOf(row[Competitions.startDate], RaceDiary.zoneOf(row[Competitions.timeZoneId])).toString()
                if ((from != null && date < from) || (to != null && date > to)) return@mapNotNull null
                val entry = RaceResults.entryOf(row)
                val summary = entry.summary
                val competitionId = row[Competitions.id]
                RaceResultResponse(
                    competitionId = competitionId,
                    competitionTitle = row[Competitions.title],
                    date = date,
                    participantId = row[OrienteeringParticipants.id],
                    groupName = summary.groupName,
                    status = summary.status,
                    rank = summary.rank,
                    rankedCount = summary.rankedCount,
                    timeSeconds = summary.totalTimeSeconds?.takeIf { it > 0 }?.plus(summary.penaltySeconds),
                    gapSeconds = summary.gapSeconds,
                    totalScore = summary.totalScore,
                    resultLine = RaceDiary.resultLine(summary),
                    resultUrl = "$webBaseUrl/competition/$competitionId"
                )
            }
            .sortedBy { it.date }
    }

    private companion object {
        val PUBLISHED = listOf("PRELIMINARY", "OFFICIAL")
    }
}
