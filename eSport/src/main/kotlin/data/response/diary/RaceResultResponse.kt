package com.competra.data.response.diary

import com.google.gson.annotations.SerializedName

/**
 * Результат пользователя на соревновании Competra — для карточки плановой «Старт» до синка тренировки и для
 * старых тренировок (`GET /diary/race-results`, этап 3в). Только соревнования с опубликованными результатами.
 */
data class RaceResultResponse(
    @SerializedName("competitionId") val competitionId: String,
    @SerializedName("competitionTitle") val competitionTitle: String,
    /** День старта `YYYY-MM-DD` в поясе соревнования. */
    @SerializedName("date") val date: String,
    @SerializedName("participantId") val participantId: String,
    @SerializedName("groupName") val groupName: String,
    /** FINISHED / OVERTIME / DNF / DSQ / DNS; `null` — результата нет. */
    @SerializedName("status") val status: String?,
    @SerializedName("rank") val rank: Int?,
    /** Сколько участников группы получили место. */
    @SerializedName("rankedCount") val rankedCount: Int,
    /** Время с учётом штрафа, с. */
    @SerializedName("timeSeconds") val timeSeconds: Long?,
    /** Отставание от победителя, с. */
    @SerializedName("gapSeconds") val gapSeconds: Long?,
    @SerializedName("totalScore") val totalScore: Int?,
    /** Готовая строка «3 место из 27 · 42:15 · +3:40 · М21». */
    @SerializedName("resultLine") val resultLine: String,
    /** Страница результатов в вебе. */
    @SerializedName("resultUrl") val resultUrl: String
)
