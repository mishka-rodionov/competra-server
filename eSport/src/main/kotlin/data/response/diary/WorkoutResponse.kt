package com.competra.data.response.diary

import com.competra.data.requests.diary.AzimuthLegResultDto
import com.competra.data.requests.diary.WorkoutLapDto
import com.competra.data.requests.diary.WorkoutSourceLinkDto
import com.google.gson.annotations.SerializedName

data class WorkoutResponse(
    @SerializedName("id") val id: Long,
    @SerializedName("sportType") val sportType: String,
    @SerializedName("status") val status: String,
    @SerializedName("scheduledDate") val scheduledDate: Long?,
    @SerializedName("startedAt") val startedAt: Long?,
    @SerializedName("durationSeconds") val durationSeconds: Int?,
    @SerializedName("distanceMeters") val distanceMeters: Int?,
    @SerializedName("elevationGainMeters") val elevationGainMeters: Int?,
    @SerializedName("notes") val notes: String?,
    @SerializedName("trackEncoded") val trackEncoded: String? = null,
    @SerializedName("heartRateEncoded") val heartRateEncoded: String? = null,
    @SerializedName("avgHeartRate") val avgHeartRate: Int? = null,
    @SerializedName("maxHeartRate") val maxHeartRate: Int? = null,
    @SerializedName("trainingKind") val trainingKind: String = "REGULAR",
    @SerializedName("trainingCourseId") val trainingCourseId: Long? = null,
    @SerializedName("azimuthMode") val azimuthMode: String? = null,
    @SerializedName("corridorHalfWidthMeters") val corridorHalfWidthMeters: Int? = null,
    @SerializedName("medianGpsAccuracyMeters") val medianGpsAccuracyMeters: Double? = null,
    @SerializedName("azimuthLegs") val azimuthLegs: List<AzimuthLegResultDto> = emptyList(),
    @SerializedName("plannedSessionId") val plannedSessionId: Long? = null,
    @SerializedName("workoutType") val workoutType: String? = null,
    @SerializedName("rpe") val rpe: Int? = null,
    /** APP / MANUAL / FILE / COMPETITION / HEALTH_CONNECT / POLAR; `null` — тренировка до этапа 3в. */
    @SerializedName("source") val source: String? = null,
    /** У тренировки-старта — id участника соревнования (копия связи основного источника). */
    @SerializedName("externalId") val externalId: String? = null,
    /** Кто записал тренировку у источника: «Garmin Connect», «Polar Flow», «Samsung Health». */
    @SerializedName("sourceApp") val sourceApp: String? = null,
    /** Все внешние id тренировки (`workout_source_links`) по источнику и id. */
    @SerializedName("sourceLinks") val sourceLinks: List<WorkoutSourceLinkDto> = emptyList(),
    /** Соревнование тренировки-старта — ссылка «Результаты соревнования». */
    @SerializedName("sourceCompetitionId") val sourceCompetitionId: String? = null,
    /** Время по зонам, введённое вручную: пять секунд Z1..Z5; `null` — не введены. */
    @SerializedName("manualZoneSeconds") val manualZoneSeconds: List<Int>? = null,
    /** Круги тренировки по порядку (`workout_laps`). */
    @SerializedName("laps") val laps: List<WorkoutLapDto> = emptyList(),
    /** Надгробие удалённой тренировки — только в `GET /diary/workouts?includeDeleted=true` и в ответе upsert. */
    @SerializedName("isDeleted") val isDeleted: Boolean = false,
    @SerializedName("runDetails") val runDetails: RunDetailsResponse? = null,
    @SerializedName("bikeDetails") val bikeDetails: BikeDetailsResponse? = null,
    @SerializedName("skiDetails") val skiDetails: SkiDetailsResponse? = null,
    @SerializedName("updatedAt") val updatedAt: Long = 0L
)

data class RunDetailsResponse(
    @SerializedName("cadenceSpm") val cadenceSpm: Int?
)

data class BikeDetailsResponse(
    @SerializedName("cadenceRpm") val cadenceRpm: Int?,
    @SerializedName("powerWatts") val powerWatts: Int?
)

data class SkiDetailsResponse(
    @SerializedName("style") val style: String
)
