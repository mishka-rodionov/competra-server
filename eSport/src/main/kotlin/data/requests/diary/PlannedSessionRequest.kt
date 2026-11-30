package com.competra.data.requests.diary

import com.google.gson.annotations.SerializedName

/**
 * Запрос на создание/обновление плановой тренировки. Как у тренировок — без конфликт-резолвинга
 * (last-write-wins), сервер ориентируется на [plannedSessionId].
 */
data class PlannedSessionRequest(
    @SerializedName("plannedSessionId") val plannedSessionId: Long?,
    /** День `YYYY-MM-DD`; неверный формат — 400. */
    @SerializedName("plannedDate") val plannedDate: String?,
    @SerializedName("sportType") val sportType: String?,
    /** `WorkoutType`; неизвестное значение — OTHER. */
    @SerializedName("workoutType") val workoutType: String?,
    /** REGULAR (по умолчанию) / AZIMUTH. */
    @SerializedName("trainingKind") val trainingKind: String? = null,
    @SerializedName("title") val title: String? = null,
    @SerializedName("description") val description: String? = null,
    @SerializedName("targetDurationSeconds") val targetDurationSeconds: Int? = null,
    @SerializedName("targetDistanceMeters") val targetDistanceMeters: Int? = null,
    /** HEART_RATE_ZONE (значение 1–5) / RPE (1–10); вне диапазона — интенсивность не задана. */
    @SerializedName("targetIntensityType") val targetIntensityType: String? = null,
    @SerializedName("targetIntensityValue") val targetIntensityValue: Int? = null,
    /** Серверный id тренировочной дистанции того же пользователя; чужая или неизвестная — null. */
    @SerializedName("trainingCourseId") val trainingCourseId: Long? = null,
    @SerializedName("sortOrder") val sortOrder: Int? = null,
    /** Приоритет старта A / B / C — только у типа RACE; незнакомое значение — не задан. */
    @SerializedName("racePriority") val racePriority: String? = null,
    /** Причина пропуска (`SkipReason`); `null` — пропуска нет, незнакомая — OTHER. */
    @SerializedName("skipReason") val skipReason: String? = null,
    /** Заметка к пропуску, до 500 символов; без причины не сохраняется. */
    @SerializedName("skipNote") val skipNote: String? = null
)
