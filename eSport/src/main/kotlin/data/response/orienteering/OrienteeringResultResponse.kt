package com.competra.data.response.orienteering

import com.google.gson.annotations.SerializedName

data class OrienteeringResultResponse(
    @SerializedName("id") val id: String,
    @SerializedName("competitionId") val competitionId: String,
    @SerializedName("groupId") val groupId: Long,
    @SerializedName("participantId") val participantId: String,
    @SerializedName("startTime") val startTime: Long?,
    @SerializedName("finishTime") val finishTime: Long?,
    @SerializedName("totalTime") val totalTime: Long?,
    @SerializedName("rank") val rank: Int?,
    @SerializedName("status") val status: String,
    @SerializedName("penaltyTime") val penaltyTime: Long,
    @SerializedName("totalScore") val totalScore: Int? = null,
    @SerializedName("scorePenalty") val scorePenalty: Int = 0,
    @SerializedName("splits") val splits: List<SplitTimeResponse>?,
    @SerializedName("isEditable") val isEditable: Boolean,
    @SerializedName("isEdited") val isEdited: Boolean,
    /** Статус выставлен организатором вручную («Снят» / «Засчитать»). */
    @SerializedName("isStatusManual") val isStatusManual: Boolean = false,
    /** Время считывания чипа на финише (Unix ms); null — неизвестно. */
    @SerializedName("readAt") val readAt: Long? = null,
    /** Заход; null — соревнование без заходов. */
    @SerializedName("runId") val runId: String? = null,
    /** Каким чипом бежали; null — неизвестно. */
    @SerializedName("chipNumber") val chipNumber: Long? = null,
    /** `clearTime` чипа на момент считывания (Unix ms). */
    @SerializedName("chipClearTime") val chipClearTime: Long? = null,
    @SerializedName("updatedAt") val updatedAt: Long = 0L
)

data class SplitTimeResponse(
    @SerializedName("controlPoint") val controlPoint: Int,
    @SerializedName("timestamp") val timestamp: Long
)
