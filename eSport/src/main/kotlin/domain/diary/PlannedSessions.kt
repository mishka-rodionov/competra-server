package com.competra.domain.diary

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException

/**
 * Тип тренировки — что за работа (не путать с видом спорта и с [TrainingKind]). Общий для плановой
 * и выполненной тренировки дневника. Те же значения в Android (`WorkoutType`) и вебе.
 */
enum class WorkoutType { EASY, LONG, TEMPO, INTERVALS, TECHNIQUE, STRENGTH, RECOVERY, RACE, OTHER }

/** Причина пропуска плановой («Пропущу…», этап 3г). */
enum class SkipReason { ILLNESS, INJURY, FATIGUE, WEATHER, WORK, FAMILY, OTHER }

/** Как задана целевая интенсивность плановой тренировки. */
enum class TargetIntensityType { HEART_RATE_ZONE, RPE }

/** Целевая интенсивность после проверки: тип и значение всегда вместе. */
data class TargetIntensity(val type: TargetIntensityType, val value: Int)

/**
 * Правила приёма полей плана и нагрузки от клиента (спека `training-plan.md`, этап 2). Расчёты
 * (статус плановой, sRPE, TRIMP) делают клиенты; сервер только не пускает в базу неверные значения.
 */
object PlannedSessions {

    /** Шкала RPE (субъективная тяжесть). */
    val RPE_RANGE = 1..10

    /** Номера пульсовых зон. */
    val HEART_RATE_ZONE_RANGE = 1..5

    const val MAX_TITLE_LENGTH = 200
    const val MAX_DESCRIPTION_LENGTH = 2000

    /** Длительность и дистанция цели не больше суток и 1000 км — защита от опечаток. */
    const val MAX_TARGET_DURATION_SECONDS = 24 * 3600
    const val MAX_TARGET_DISTANCE_METERS = 1_000_000

    private val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ISO_LOCAL_DATE

    /**
     * День плановой тренировки — строка `YYYY-MM-DD` (не Unix ms: план — это день, а не момент).
     * `null` — неверный формат или несуществующая дата.
     */
    fun plannedDateOf(value: String?): String? {
        if (value == null || value.length != 10) return null
        return try {
            LocalDate.parse(value, DATE_FORMAT).format(DATE_FORMAT)
        } catch (_: DateTimeParseException) {
            null
        }
    }

    /** Тип тренировки плановой; неизвестное значение и `null` — [WorkoutType.OTHER]. */
    fun plannedWorkoutTypeOf(value: String?): WorkoutType =
        WorkoutType.entries.firstOrNull { it.name == value } ?: WorkoutType.OTHER

    /** Тип выполненной тренировки; `null` и неизвестное значение — не указан. */
    fun workoutTypeOf(value: String?): WorkoutType? = WorkoutType.entries.firstOrNull { it.name == value }

    /** RPE в шкале 1–10; иначе — не поставлен. */
    fun rpeOf(value: Int?): Int? = value?.takeIf { it in RPE_RANGE }

    /** Целевая интенсивность: зона 1–5 или RPE 1–10; иначе — не задана. */
    fun targetIntensityOf(type: String?, value: Int?): TargetIntensity? {
        val intensityType = TargetIntensityType.entries.firstOrNull { it.name == type } ?: return null
        val range = when (intensityType) {
            TargetIntensityType.HEART_RATE_ZONE -> HEART_RATE_ZONE_RANGE
            TargetIntensityType.RPE -> RPE_RANGE
        }
        return value?.takeIf { it in range }?.let { TargetIntensity(intensityType, it) }
    }

    /** Целевая длительность, с: положительная и не больше суток. */
    fun targetDurationOf(value: Int?): Int? = value?.takeIf { it in 1..MAX_TARGET_DURATION_SECONDS }

    /** Целевая дистанция, м: положительная и не больше 1000 км. */
    fun targetDistanceOf(value: Int?): Int? = value?.takeIf { it in 1..MAX_TARGET_DISTANCE_METERS }

    /** Короткий заголовок: обрезанный, пустой — `null`. */
    fun titleOf(value: String?): String? = value?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_TITLE_LENGTH)

    const val MAX_SKIP_NOTE_LENGTH = 500

    /** Причина пропуска; незнакомое значение — «Другое», `null` — пропуска нет. */
    fun skipReasonOf(value: String?): SkipReason? =
        value?.let { reason -> SkipReason.entries.firstOrNull { it.name == reason } ?: SkipReason.OTHER }

    /** Заметка к пропуску — только вместе с причиной. */
    fun skipNoteOf(reason: SkipReason?, value: String?): String? =
        reason?.let { value?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_SKIP_NOTE_LENGTH) }

    /** Задание целиком: пустое — `null`. */
    fun descriptionOf(value: String?): String? =
        value?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_DESCRIPTION_LENGTH)
}
