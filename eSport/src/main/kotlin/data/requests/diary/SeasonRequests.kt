package com.competra.data.requests.diary

import com.google.gson.annotations.SerializedName

/** Сезон дневника (этап 3а): upsert без 409, сервер ориентируется на [seasonId]. */
data class SeasonRequest(
    @SerializedName("seasonId") val seasonId: Long?,
    /** До 200 символов, обязательно. */
    @SerializedName("title") val title: String?,
    /** День `YYYY-MM-DD`; начало не позже конца, сезон не длиннее двух лет — иначе 400. */
    @SerializedName("startDate") val startDate: String?,
    @SerializedName("endDate") val endDate: String?,
    @SerializedName("goal") val goal: String? = null
)

/** Блок плана (этап 3а): даты приводятся к целым неделям, 1–8 недель — иначе 400. */
data class TrainingBlockRequest(
    @SerializedName("trainingBlockId") val trainingBlockId: Long?,
    /** Серверный id своего сезона; чужой или неизвестный — блок вне сезона. */
    @SerializedName("seasonId") val seasonId: Long? = null,
    @SerializedName("startDate") val startDate: String?,
    @SerializedName("endDate") val endDate: String?,
    /** BASE / BUILD / PEAK / RACE / RECOVERY / TRANSITION; незнакомая — 400. */
    @SerializedName("phase") val phase: String?,
    @SerializedName("title") val title: String? = null,
    @SerializedName("targetWeeklyDurationSeconds") val targetWeeklyDurationSeconds: Int? = null,
    /** Пять долей Z1..Z5, сумма 100; иначе — не задано. */
    @SerializedName("targetZoneShare") val targetZoneShare: List<Int>? = null,
    @SerializedName("notes") val notes: String? = null
)
