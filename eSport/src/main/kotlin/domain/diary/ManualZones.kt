package com.competra.domain.diary

/**
 * Время по зонам, введённое вручную у тренировки без пульса (спека `training-plan-stages-3-4.md`, этап 4е, разделы
 * 13.3 и 13.5): пять целых секунд Z1..Z5. Сервер проверяет только форму — пять значений не меньше нуля; сумму
 * против длительности тренировки проверяет клиент (редактор), приоритет пульса над ручными зонами — тоже клиент.
 */
object ManualZones {

    /** Число зон (Z1..Z5). */
    const val ZONES_COUNT = 5

    /** Ручные зоны из запроса: ровно пять значений ≥ 0; иначе (и пустой список) — `null`, «не введены». */
    fun of(value: List<Int>?): List<Int>? =
        value?.takeIf { seconds -> seconds.size == ZONES_COUNT && seconds.all { it >= 0 } }

    /** JSON колонки `workouts.manual_zone_seconds`: `[0,1800,600,0,0]`; неподходящее значение — `null`. */
    fun toJson(value: List<Int>?): String? = of(value)?.joinToString(",", "[", "]")

    /** Разбор колонки `workouts.manual_zone_seconds`; битое значение — `null`. */
    fun fromJson(value: String?): List<Int>? = value
        ?.trim()?.removePrefix("[")?.removeSuffix("]")
        ?.split(",")?.map { it.trim().toIntOrNull() ?: return null }
        ?.let(::of)
}
