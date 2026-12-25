package com.competra.data.response.orienteering

import com.google.gson.annotations.SerializedName

/** Заходы соревнования и сетка «группа × заход → дистанция». Пустые списки — соревнование без заходов. */
data class CompetitionRunsResponse(
    @SerializedName("competitionId") val competitionId: String,
    @SerializedName("runs") val runs: List<CompetitionRunResponse>,
    @SerializedName("groupDistances") val groupDistances: List<RunGroupDistanceResponse>
)

data class CompetitionRunResponse(
    @SerializedName("id") val id: String,
    @SerializedName("competitionId") val competitionId: String,
    @SerializedName("orderIndex") val orderIndex: Int,
    @SerializedName("title") val title: String,
    @SerializedName("counted") val counted: Boolean,
    @SerializedName("updatedAt") val updatedAt: Long
)

data class RunGroupDistanceResponse(
    @SerializedName("runId") val runId: String,
    @SerializedName("groupId") val groupId: Long,
    @SerializedName("distanceId") val distanceId: Long
)

/** Привязка чипа к участнику. */
data class ChipAssignmentResponse(
    @SerializedName("id") val id: String,
    @SerializedName("competitionId") val competitionId: String,
    @SerializedName("chipNumber") val chipNumber: Long,
    @SerializedName("participantId") val participantId: String,
    @SerializedName("runId") val runId: String?,
    @SerializedName("issuedAt") val issuedAt: Long,
    @SerializedName("issuedWhere") val issuedWhere: String,
    @SerializedName("releasedAt") val releasedAt: Long?,
    @SerializedName("releaseReason") val releaseReason: String?,
    @SerializedName("resultId") val resultId: String?,
    @SerializedName("isDeleted") val isDeleted: Boolean,
    @SerializedName("updatedAt") val updatedAt: Long
)

/**
 * Итог соревнования с заходами (`GET competitions/{id}/standings`) — по группам.
 * Места в заходах — `rank` результатов; итог вычисляется при каждом запросе.
 */
data class RunStandingsResponse(
    @SerializedName("competitionId") val competitionId: String,
    @SerializedName("runs") val runs: List<CompetitionRunResponse>,
    @SerializedName("groups") val groups: List<GroupRunStandingResponse>
)

data class GroupRunStandingResponse(
    @SerializedName("groupId") val groupId: Long,
    @SerializedName("title") val title: String,
    /** Заходы группы (есть дистанция в сетке) в порядке проведения. */
    @SerializedName("runIds") val runIds: List<String>,
    @SerializedName("rows") val rows: List<RunStandingRowResponse>
)

data class RunStandingRowResponse(
    @SerializedName("participantId") val participantId: String,
    @SerializedName("firstName") val firstName: String,
    @SerializedName("lastName") val lastName: String,
    @SerializedName("commandName") val commandName: String?,
    @SerializedName("isOutOfCompetition") val isOutOfCompetition: Boolean,
    /** FINISHED — все зачётные заходы финишированы, иначе «худший» статус. */
    @SerializedName("status") val status: String,
    /** Сумма (время + штраф) финишированных зачётных заходов, секунды. */
    @SerializedName("totalSeconds") val totalSeconds: Long?,
    @SerializedName("rank") val rank: Int?,
    @SerializedName("runs") val runs: List<RunStandingCellResponse>
)

data class RunStandingCellResponse(
    @SerializedName("runId") val runId: String,
    @SerializedName("status") val status: String?,
    @SerializedName("totalTime") val totalTime: Long?,
    @SerializedName("penaltyTime") val penaltyTime: Long,
    @SerializedName("rank") val rank: Int?
)
