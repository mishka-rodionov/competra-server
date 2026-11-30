package com.competra.domain.diary

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/** Фаза блока плана (спека `training-plan-stages-3-4.md`, раздел 3.1). */
enum class TrainingPhase { BASE, BUILD, PEAK, RACE, RECOVERY, TRANSITION }

/** Даты блока после приведения к целым неделям. */
data class BlockWeeks(val startDate: String, val endDate: String, val weeksCount: Int)

/**
 * Правила приёма сезона и блоков плана (этап 3а). Сервер пересечения блоков не проверяет: синк без 409 не
 * должен падать на гонке двух устройств — пересечение показывает клиент.
 */
object SeasonPlan {

    const val MAX_TITLE_LENGTH = 200
    const val MAX_GOAL_LENGTH = 500
    const val MAX_NOTES_LENGTH = 2000

    /** Блок — от 1 до 8 недель. */
    val BLOCK_WEEKS_RANGE = 1..8

    /** Сезон не длиннее двух лет — защита от опечатки в годе. */
    private const val MAX_SEASON_DAYS = 2 * 366L

    /** Число зон в распределении времени по зонам (Z1..Z5). */
    const val ZONES_COUNT = 5

    /** Фаза блока; незнакомая — `null` (запрос отклоняется). */
    fun phaseOf(value: String?): TrainingPhase? = TrainingPhase.entries.firstOrNull { it.name == value }

    /** Даты сезона: обе — дни `YYYY-MM-DD`, начало не позже конца, не длиннее двух лет; иначе `null`. */
    fun seasonDatesOf(start: String?, end: String?): Pair<String, String>? {
        val from = PlannedSessions.plannedDateOf(start)?.let(LocalDate::parse) ?: return null
        val to = PlannedSessions.plannedDateOf(end)?.let(LocalDate::parse) ?: return null
        if (to.isBefore(from) || ChronoUnit.DAYS.between(from, to) > MAX_SEASON_DAYS) return null
        return from.toString() to to.toString()
    }

    /**
     * Даты блока, приведённые к целым неделям ISO: начало — понедельник своей недели, конец — воскресенье.
     * Больше 8 недель или конец раньше начала — `null`.
     */
    fun blockWeeksOf(start: String?, end: String?): BlockWeeks? {
        val from = PlannedSessions.plannedDateOf(start)?.let(LocalDate::parse) ?: return null
        val to = PlannedSessions.plannedDateOf(end)?.let(LocalDate::parse) ?: return null
        if (to.isBefore(from)) return null
        val monday = from.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val sunday = to.with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
        val weeks = (ChronoUnit.DAYS.between(monday, sunday) + 1).toInt() / 7
        if (weeks !in BLOCK_WEEKS_RANGE) return null
        return BlockWeeks(monday.toString(), sunday.toString(), weeks)
    }

    /** Цель распределения по зонам: пять долей 0–100 % с суммой 100; иначе — не задана. */
    fun zoneShareOf(value: List<Int>?): List<Int>? =
        value?.takeIf { shares -> shares.size == ZONES_COUNT && shares.all { it in 0..100 } && shares.sum() == 100 }

    /** JSON колонки `target_zone_share`: `[80,10,5,3,2]`. */
    fun zoneShareToJson(value: List<Int>?): String? = value?.joinToString(",", "[", "]")

    /** Разбор колонки `target_zone_share`; битое значение — `null`. */
    fun zoneShareFromJson(value: String?): List<Int>? = value
        ?.trim()?.removePrefix("[")?.removeSuffix("]")
        ?.split(",")?.map { it.trim().toIntOrNull() ?: return null }
        ?.let(::zoneShareOf)

    /** Целевой объём недели блока, с: от 1 с до 7 суток. */
    fun targetWeeklyDurationOf(value: Int?): Int? = value?.takeIf { it in 1..7 * 24 * 3600 }

    /** Текстовое поле: обрезанное, пустое — `null`. */
    fun textOf(value: String?, maxLength: Int): String? = value?.trim()?.takeIf { it.isNotEmpty() }?.take(maxLength)
}
