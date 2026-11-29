package com.competra.domain.diary

/** Вид тренировки дневника. */
enum class TrainingKind { REGULAR, AZIMUTH }

/** Режим обратной связи азимутной тренировки (см. спеку `azimuth-training.md`, раздел 2). */
enum class AzimuthMode { BLIND, CORRIDOR, COACH }

/** Откуда взята тренировочная дистанция. */
enum class TrainingCourseSource { COMPETITION_DISTANCE, MANUAL, WEB_IMPORT, IOF_IMPORT }

/**
 * Правила приёма полей азимутной тренировки от клиента. Пороги самой тренировки считает телефон
 * (`AzimuthDefaults` в Android `:domain`); сервер только не пускает в базу заведомо неверные значения.
 */
object AzimuthTraining {

    /** Допустимая полуширина коридора, м — та же, что настраивается в приложении. */
    val CORRIDOR_HALF_WIDTH_RANGE = 10..50

    /** Сколько точек может быть у тренировочной дистанции. */
    const val MAX_COURSE_POINTS = 100

    /** Максимальная длина подписи точки. */
    const val MAX_LABEL_LENGTH = 50

    /** Вид тренировки; неизвестное значение и `null` — обычная тренировка. */
    fun trainingKindOf(value: String?): TrainingKind =
        TrainingKind.entries.firstOrNull { it.name == value } ?: TrainingKind.REGULAR

    /** Режим; неизвестное значение — `null`. */
    fun azimuthModeOf(value: String?): AzimuthMode? = AzimuthMode.entries.firstOrNull { it.name == value }

    /** Источник дистанции; неизвестное значение — MANUAL. */
    fun courseSourceOf(value: String?): TrainingCourseSource =
        TrainingCourseSource.entries.firstOrNull { it.name == value } ?: TrainingCourseSource.MANUAL

    /** Полуширина коридора в допустимом диапазоне; `null` — не задана. */
    fun corridorHalfWidthOf(value: Int?): Int? =
        value?.coerceIn(CORRIDOR_HALF_WIDTH_RANGE.first, CORRIDOR_HALF_WIDTH_RANGE.last)

    /** Медианная точность GPS: только правдоподобные значения (0–500 м). */
    fun medianAccuracyOf(value: Double?): Double? = value?.takeIf { it.isFinite() && it > 0.0 && it <= 500.0 }

    /** Корректны ли координаты точки (WGS84). */
    fun isValidPoint(latitude: Double, longitude: Double): Boolean =
        latitude.isFinite() && longitude.isFinite() && latitude in -90.0..90.0 && longitude in -180.0..180.0
}
