package com.competra.data.requests.diary

import com.google.gson.annotations.SerializedName

/**
 * Запрос на создание/обновление тренировки дневника. Синк упрощённый (без
 * конфликт-резолвинга) — сервер всегда перезаписывает запись, ориентируясь на [workoutId].
 */
data class WorkoutRequest(
    @SerializedName("workoutId") val workoutId: Long?,
    @SerializedName("sportType") val sportType: String,
    @SerializedName("status") val status: String,
    @SerializedName("scheduledDate") val scheduledDate: Long?,
    @SerializedName("startedAt") val startedAt: Long?,
    @SerializedName("durationSeconds") val durationSeconds: Int?,
    @SerializedName("distanceMeters") val distanceMeters: Int?,
    @SerializedName("elevationGainMeters") val elevationGainMeters: Int?,
    @SerializedName("notes") val notes: String?,
    @SerializedName("trackEncoded") val trackEncoded: String? = null,
    /** Пульс тренировки (`HeartRateCodec`), null — пульса нет. */
    @SerializedName("heartRateEncoded") val heartRateEncoded: String? = null,
    @SerializedName("avgHeartRate") val avgHeartRate: Int? = null,
    @SerializedName("maxHeartRate") val maxHeartRate: Int? = null,
    /** REGULAR (по умолчанию) / AZIMUTH. */
    @SerializedName("trainingKind") val trainingKind: String? = null,
    /** Серверный id тренировочной дистанции того же пользователя; чужая или неизвестная — сохраняется null. */
    @SerializedName("trainingCourseId") val trainingCourseId: Long? = null,
    /** BLIND / CORRIDOR / COACH. */
    @SerializedName("azimuthMode") val azimuthMode: String? = null,
    @SerializedName("corridorHalfWidthMeters") val corridorHalfWidthMeters: Int? = null,
    @SerializedName("medianGpsAccuracyMeters") val medianGpsAccuracyMeters: Double? = null,
    /** Итоги перегонов азимутной тренировки; заменяют сохранённые целиком. */
    @SerializedName("azimuthLegs") val azimuthLegs: List<AzimuthLegResultDto>? = null,
    /**
     * Серверный id плановой тренировки того же пользователя (не удалённой); иначе сохраняется null.
     * Привязка переносит ссылку: у других тренировок с этой плановой она обнуляется.
     */
    @SerializedName("plannedSessionId") val plannedSessionId: Long? = null,
    /** `WorkoutType`; null и неизвестное значение — не указан. */
    @SerializedName("workoutType") val workoutType: String? = null,
    /** Субъективная тяжесть 1–10; вне шкалы — не поставлена. */
    @SerializedName("rpe") val rpe: Int? = null,
    /**
     * Откуда тренировка: APP / MANUAL / FILE / HEALTH_CONNECT (`WorkoutSource`); `null` — не менять. COMPETITION,
     * POLAR, `externalId` и `sourceCompetitionId` ставит только сервер (тренировки-старты 3в, облака И2).
     */
    @SerializedName("source") val source: String? = null,
    /** Кто записал тренировку у источника («Garmin Connect», «Polar Flow»), до 100 символов; `null` — не менять. */
    @SerializedName("sourceApp") val sourceApp: String? = null,
    /**
     * Внешние id Health Connect (`[{source: HEALTH_CONNECT, externalId}]`) — заменяют связи Health Connect тренировки
     * целиком; `null` (поля нет) — не трогать. Другие источники в списке игнорируются. Если такой id уже связан с другой
     * тренировкой пользователя, запрос без `workoutId` обновляет её (а удалённую не восстанавливает — ответ надгробием).
     */
    @SerializedName("sourceLinks") val sourceLinks: List<WorkoutSourceLinkDto>? = null,
    /**
     * Время по зонам, введённое вручную (этап 4е): пять секунд Z1..Z5. Не пять значений или есть отрицательное —
     * сохраняется `null`; `null` (поля нет) — тоже `null`: поле заменяется, как остальные поля тренировки.
     */
    @SerializedName("manualZoneSeconds") val manualZoneSeconds: List<Int>? = null,
    /** Круги тренировки — заменяют сохранённые целиком; `null` (поля нет) — круги не трогаются. */
    @SerializedName("laps") val laps: List<WorkoutLapDto>? = null,
    @SerializedName("runDetails") val runDetails: RunDetailsRequest? = null,
    @SerializedName("bikeDetails") val bikeDetails: BikeDetailsRequest? = null,
    @SerializedName("skiDetails") val skiDetails: SkiDetailsRequest? = null
)

data class RunDetailsRequest(
    @SerializedName("cadenceSpm") val cadenceSpm: Int?
)

data class BikeDetailsRequest(
    @SerializedName("cadenceRpm") val cadenceRpm: Int?,
    @SerializedName("powerWatts") val powerWatts: Int?
)

data class SkiDetailsRequest(
    @SerializedName("style") val style: String
)
