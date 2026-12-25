package com.competra.data.requests.orienteering

import com.google.gson.annotations.SerializedName

data class OrienteeringResultRequest(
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
    @SerializedName("splits") val splits: List<SplitTimeRequest>?,
    @SerializedName("isEditable") val isEditable: Boolean,
    @SerializedName("isEdited") val isEdited: Boolean,
    /** Статус выставлен организатором вручную. null — не менять (старые клиенты и веб поле не знают). */
    @SerializedName("isStatusManual") val isStatusManual: Boolean? = null,
    /** Время считывания чипа на финише (Unix ms). null — не менять. */
    @SerializedName("readAt") val readAt: Long? = null,
    /** Заход ([com.competra.data.database.entity.CompetitionRuns]); null — соревнование без заходов. */
    @SerializedName("runId") val runId: String? = null,
    /** Каким чипом бежали. null — не менять. */
    @SerializedName("chipNumber") val chipNumber: Long? = null,
    /** `clearTime` чипа на момент считывания (Unix ms). null — не менять. */
    @SerializedName("chipClearTime") val chipClearTime: Long? = null,
    @SerializedName("serverUpdatedAt") val serverUpdatedAt: Long? = null
)

data class SplitTimeRequest(
    @SerializedName("controlPoint") val controlPoint: Int,
    @SerializedName("timestamp") val timestamp: Long
)
