package com.competra.data.response.diary

import com.google.gson.annotations.SerializedName

/** Сезон дневника; удалённые ([isDeleted]) тоже отдаются — для синка. */
data class SeasonResponse(
    @SerializedName("id") val id: Long,
    @SerializedName("title") val title: String,
    @SerializedName("startDate") val startDate: String,
    @SerializedName("endDate") val endDate: String,
    @SerializedName("goal") val goal: String?,
    @SerializedName("isDeleted") val isDeleted: Boolean,
    @SerializedName("updatedAt") val updatedAt: Long
)

/** Блок плана; удалённые тоже отдаются. */
data class TrainingBlockResponse(
    @SerializedName("id") val id: Long,
    @SerializedName("seasonId") val seasonId: Long?,
    @SerializedName("startDate") val startDate: String,
    @SerializedName("endDate") val endDate: String,
    @SerializedName("phase") val phase: String,
    @SerializedName("title") val title: String?,
    @SerializedName("targetWeeklyDurationSeconds") val targetWeeklyDurationSeconds: Int?,
    @SerializedName("targetZoneShare") val targetZoneShare: List<Int>?,
    @SerializedName("notes") val notes: String?,
    @SerializedName("isDeleted") val isDeleted: Boolean,
    @SerializedName("updatedAt") val updatedAt: Long
)
