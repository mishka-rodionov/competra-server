package com.competra.data.response.diary

import com.google.gson.annotations.SerializedName

/** Плановая тренировка дневника; удалённые ([isDeleted]) тоже отдаются — для синка. */
data class PlannedSessionResponse(
    @SerializedName("id") val id: Long,
    @SerializedName("plannedDate") val plannedDate: String,
    @SerializedName("sportType") val sportType: String,
    @SerializedName("workoutType") val workoutType: String,
    @SerializedName("trainingKind") val trainingKind: String,
    @SerializedName("title") val title: String?,
    @SerializedName("description") val description: String?,
    @SerializedName("targetDurationSeconds") val targetDurationSeconds: Int?,
    @SerializedName("targetDistanceMeters") val targetDistanceMeters: Int?,
    @SerializedName("targetIntensityType") val targetIntensityType: String?,
    @SerializedName("targetIntensityValue") val targetIntensityValue: Int?,
    @SerializedName("trainingCourseId") val trainingCourseId: Long?,
    @SerializedName("sortOrder") val sortOrder: Int,
    /** Приоритет старта A / B / C у плановой типа RACE. */
    @SerializedName("racePriority") val racePriority: String?,
    /** Соревнование Competra, из регистрации на которое сервер создал плановую; дату и вид спорта она берёт оттуда. */
    @SerializedName("sourceCompetitionId") val sourceCompetitionId: String?,
    /** День многодневного соревнования (0 — первый). */
    @SerializedName("sourceDay") val sourceDay: Int?,
    @SerializedName("skipReason") val skipReason: String?,
    @SerializedName("skipNote") val skipNote: String?,
    @SerializedName("isDeleted") val isDeleted: Boolean,
    @SerializedName("updatedAt") val updatedAt: Long
)
