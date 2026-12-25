package com.competra.data.requests.orienteering

import com.google.gson.annotations.SerializedName

/**
 * Заходы соревнования и сетка «группа × заход → дистанция» целиком (`POST save/runs`).
 * Заходы, которых нет в [runs], помечаются удалёнными; сетка соревнования заменяется [groupDistances].
 */
data class SaveCompetitionRunsRequest(
    @SerializedName("competitionId") val competitionId: String,
    @SerializedName("runs") val runs: List<CompetitionRunRequest>,
    @SerializedName("groupDistances") val groupDistances: List<RunGroupDistanceRequest>
)

/** Заход: id — клиентский UUID. */
data class CompetitionRunRequest(
    @SerializedName("id") val id: String,
    @SerializedName("orderIndex") val orderIndex: Int,
    @SerializedName("title") val title: String,
    @SerializedName("counted") val counted: Boolean = true
)

/** Дистанция группы в заходе: серверные id группы и дистанции. */
data class RunGroupDistanceRequest(
    @SerializedName("runId") val runId: String,
    @SerializedName("groupId") val groupId: Long,
    @SerializedName("distanceId") val distanceId: Long
)

/** Привязка чипа к участнику (docs/specs/chip-reuse.md); `POST save/chip-assignments` пачкой. */
data class ChipAssignmentRequest(
    @SerializedName("id") val id: String,
    @SerializedName("competitionId") val competitionId: String,
    @SerializedName("chipNumber") val chipNumber: Long,
    @SerializedName("participantId") val participantId: String,
    @SerializedName("runId") val runId: String? = null,
    @SerializedName("issuedAt") val issuedAt: Long,
    /** START / FINISH / MANUAL. */
    @SerializedName("issuedWhere") val issuedWhere: String,
    @SerializedName("releasedAt") val releasedAt: Long? = null,
    /** READ / MANUAL / REASSIGNED. */
    @SerializedName("releaseReason") val releaseReason: String? = null,
    @SerializedName("resultId") val resultId: String? = null,
    @SerializedName("isDeleted") val isDeleted: Boolean = false
)
