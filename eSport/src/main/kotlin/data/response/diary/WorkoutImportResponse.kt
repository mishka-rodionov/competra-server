package com.competra.data.response.diary

import com.competra.data.requests.diary.WorkoutLapDto
import com.competra.domain.diary.fileimport.ImportedWorkout
import com.google.gson.annotations.SerializedName

/**
 * Ответ `POST /api/diary/import`: разобранный файл, ничего не сохранено. Веб показывает экран проверки и сохраняет
 * выбранное обычным `POST /diary/workouts`.
 *
 * @property format FIT / GPX / TCX.
 * @property workouts Черновики по сессиям файла (мультиспорт FIT — несколько), по времени начала.
 */
data class WorkoutImportResponse(
    @SerializedName("format") val format: String,
    @SerializedName("workouts") val workouts: List<WorkoutDraftResponse>
)

/**
 * Черновик тренировки из файла. Поля — как у `ImportedWorkout` на телефоне.
 *
 * @property sportType RUNNING / CYCLING / SKIING / ORIENTEERING / STRENGTH; `null` — выбирает пользователь.
 * @property sportName Вид спорта как в файле (`running`, `swimming`).
 * @property sourceApp garmin / polar / suunto / coros / wahoo / strava / other; `null` — не указан.
 * @property durationSeconds Длительность без пауз.
 * @property elapsedSeconds Полное время.
 * @property avgCadence Каденс как в файле — циклов в минуту (у бега — шаги одной ноги: в дневник × 2).
 * @property isThinned Точки прорежены до одной в секунду (больше 20 МБ или 200 000 точек).
 */
data class WorkoutDraftResponse(
    @SerializedName("format") val format: String,
    @SerializedName("sourceApp") val sourceApp: String?,
    @SerializedName("sportType") val sportType: String?,
    @SerializedName("sportName") val sportName: String?,
    @SerializedName("startedAt") val startedAt: Long,
    @SerializedName("durationSeconds") val durationSeconds: Int,
    @SerializedName("elapsedSeconds") val elapsedSeconds: Int,
    @SerializedName("distanceMeters") val distanceMeters: Int?,
    @SerializedName("elevationGainMeters") val elevationGainMeters: Int?,
    @SerializedName("trackEncoded") val trackEncoded: String?,
    @SerializedName("trackPointsCount") val trackPointsCount: Int,
    @SerializedName("heartRateEncoded") val heartRateEncoded: String?,
    @SerializedName("avgHeartRate") val avgHeartRate: Int?,
    @SerializedName("maxHeartRate") val maxHeartRate: Int?,
    @SerializedName("avgCadence") val avgCadence: Int?,
    @SerializedName("avgPowerWatts") val avgPowerWatts: Int?,
    @SerializedName("laps") val laps: List<WorkoutLapDto>,
    @SerializedName("isThinned") val isThinned: Boolean
)

/** Черновик для ответа. */
fun ImportedWorkout.toDraftResponse(): WorkoutDraftResponse = WorkoutDraftResponse(
    format = format.name,
    sourceApp = sourceApp,
    sportType = sportType?.name,
    sportName = sportName,
    startedAt = startedAt,
    durationSeconds = durationSeconds,
    elapsedSeconds = elapsedSeconds,
    distanceMeters = distanceMeters,
    elevationGainMeters = elevationGainMeters,
    trackEncoded = trackEncoded,
    trackPointsCount = trackPointsCount,
    heartRateEncoded = heartRateEncoded,
    avgHeartRate = avgHeartRate,
    maxHeartRate = maxHeartRate,
    avgCadence = avgCadence,
    avgPowerWatts = avgPowerWatts,
    laps = laps.map {
        WorkoutLapDto(
            lapIndex = it.lapIndex,
            stepIndex = it.stepIndex,
            startOffsetSeconds = it.startOffsetSeconds,
            endOffsetSeconds = it.endOffsetSeconds,
            distanceMeters = it.distanceMeters,
            avgHeartRate = it.avgHeartRate,
            avgPaceSecPerKm = it.avgPaceSecPerKm,
            targetShare = it.targetShare,
            isManual = it.isManual
        )
    },
    isThinned = isThinned
)
