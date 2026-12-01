package com.competra.domain.diary

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Приоритет старта в плане (спека `training-plan-stages-3-4.md`, раздел 5.3): A — главный, B — важный, C — тренировочный. */
enum class RacePriority { A, B, C }

/**
 * Откуда тренировка в дневнике (раздел 9.1): записана телефоном, введена вручную, импортирована из файла,
 * создана сервером из результатов соревнования, получена с часов через Health Connect (телефон, спека
 * `watch-sync.md`, этап И1) или из облака Polar (сервер, этап И2). Позже — другие производители.
 */
enum class WorkoutSource { APP, MANUAL, FILE, COMPETITION, HEALTH_CONNECT, POLAR }

/** Статусы результата соревнования (`orienteering_results.status`). */
object RaceResultStatus {
    const val FINISHED = "FINISHED"
    const val OVERTIME = "OVERTIME"
    const val DNF = "DNF"
    const val DSQ = "DSQ"
    const val DNS = "DNS"
}

/** Итог участника для дневника: место, время, отставание — то, что сервер пишет в тренировку-старт. */
data class RaceResultSummary(
    /** Статус результата; `null` — результата нет (удалён или ещё не внесён). */
    val status: String?,
    val rank: Int?,
    /** Сколько участников группы получили место. */
    val rankedCount: Int,
    /** Время на дистанции, с (без штрафа). */
    val totalTimeSeconds: Long?,
    /** Штраф, с. */
    val penaltySeconds: Long,
    /** Отставание от победителя группы, с; `null` — нет места или места по баллам. */
    val gapSeconds: Long?,
    val totalScore: Int?,
    /** Места группы считаются по баллам (score-О). */
    val ranksByScore: Boolean,
    val isOutOfCompetition: Boolean,
    val groupName: String
)

/**
 * Правила стартов в плане и тренировок-стартов из результатов (этап 3в). Чистые функции — покрыты
 * unit-тестом, вызываются из `RacePlans` и `DiaryRaceWorkouts`.
 */
object RaceDiary {

    /** Многодневное соревнование — не больше 7 плановых (по одной на день). */
    const val MAX_RACE_DAYS = 7

    /** Окно «не дублировать»: тренировка телефона, пересекающаяся со стартом ± 30 минут, — это и есть старт. */
    const val MERGE_WINDOW_MS = 30 * 60 * 1000L

    /** Окно, если время финиша неизвестно (DNF без считывания). */
    const val UNKNOWN_FINISH_WINDOW_MS = 3 * 3600 * 1000L

    /** Порог, с которого время — абсолютный Unix ms, а не смещение (до 1973 года времени нет). */
    private const val ABSOLUTE_TIME_THRESHOLD_MS = 100_000_000_000L

    private const val SEP = " · "

    /** Приоритет старта; незнакомое значение — не задан. */
    fun racePriorityOf(value: String?): RacePriority? = RacePriority.entries.firstOrNull { it.name == value }

    /** Источники, которые ставит только сервер: тренировки-старты (3в) и облака производителей (И2). */
    val SERVER_SOURCES: Set<WorkoutSource> = setOf(WorkoutSource.COMPETITION, WorkoutSource.POLAR)

    /** Источник тренировки от клиента: COMPETITION и POLAR ставит только сервер, незнакомое — не задан. */
    fun clientSourceOf(value: String?): WorkoutSource? =
        WorkoutSource.entries.firstOrNull { it.name == value }?.takeIf { it !in SERVER_SOURCES }

    /**
     * Источник внешнего id, который клиент может прислать в `sourceLinks` (`watch-sync.md`, раздел 10.2): только
     * Health Connect — id записи выдаёт телефон. Связи тренировок-стартов и облаков ведёт сервер.
     */
    fun clientLinkSourceOf(value: String?): WorkoutSource? =
        WorkoutSource.entries.firstOrNull { it.name == value }?.takeIf { it == WorkoutSource.HEALTH_CONNECT }

    /** Пояс соревнования; неверный — UTC. */
    fun zoneOf(timeZoneId: String?): ZoneId = runCatching { ZoneId.of(timeZoneId ?: "UTC") }.getOrDefault(ZoneId.of("UTC"))

    /**
     * Дни соревнования в его поясе: от дня начала до дня окончания, не больше [MAX_RACE_DAYS]. Без окончания
     * или с окончанием раньше начала — один день.
     */
    fun raceDays(startDateMs: Long, endDateMs: Long?, zone: ZoneId): List<LocalDate> {
        val first = Instant.ofEpochMilli(startDateMs).atZone(zone).toLocalDate()
        val last = endDateMs?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }?.takeIf { !it.isBefore(first) } ?: first
        return generateSequence(first) { it.plusDays(1) }
            .takeWhile { !it.isAfter(last) }
            .take(MAX_RACE_DAYS)
            .toList()
    }

    /** День тренировки или момента в поясе. */
    fun dayOf(epochMs: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate()

    /**
     * Время старта участника для тренировки: фактическое (результат, по стартовой станции), иначе по
     * протоколу, иначе начало соревнования. Небольшие значения — смещение от начала соревнования.
     */
    fun raceStartMs(resultStart: Long?, protocolStart: Long?, competitionStart: Long): Long {
        fun absolute(value: Long?): Long? = when {
            value == null || value <= 0L -> null
            value >= ABSOLUTE_TIME_THRESHOLD_MS -> value
            else -> competitionStart + value
        }
        return absolute(resultStart) ?: absolute(protocolStart) ?: competitionStart
    }

    /**
     * Длительность тренировки-старта, с: время результата; у DNF / DSQ без времени — от старта до
     * считывания на финише ([readAtMs]), если оно известно.
     */
    fun raceDurationSeconds(totalTimeSeconds: Long?, startMs: Long, readAtMs: Long?): Int? {
        totalTimeSeconds?.takeIf { it > 0 }?.let { return it.coerceAtMost(Int.MAX_VALUE.toLong()).toInt() }
        val read = readAtMs?.takeIf { it > startMs } ?: return null
        return ((read - startMs) / 1000L).toInt()
    }

    /** Тренировка-старт создаётся только для того, кто стартовал и у кого есть результат. */
    fun earnsWorkout(status: String?): Boolean = status != null && status != RaceResultStatus.DNS

    /**
     * Пересекается ли тренировка [workoutStartMs]…+[workoutDurationSeconds] с окном старта
     * ([raceStartMs] − 30 мин … финиш + 30 мин).
     */
    fun overlapsRace(workoutStartMs: Long, workoutDurationSeconds: Int?, raceStartMs: Long, raceDurationSeconds: Int?): Boolean {
        val raceEnd = raceDurationSeconds?.let { raceStartMs + it * 1000L } ?: (raceStartMs + UNKNOWN_FINISH_WINDOW_MS)
        val windowStart = raceStartMs - MERGE_WINDOW_MS
        val windowEnd = raceEnd + MERGE_WINDOW_MS
        val workoutEnd = workoutStartMs + (workoutDurationSeconds ?: 0) * 1000L
        return workoutStartMs <= windowEnd && workoutEnd >= windowStart
    }

    /** Время результата: «42:15» или «1:02:15». */
    fun formatTime(seconds: Long): String {
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        val s = seconds % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }

    /**
     * Строка результата для заметки тренировки-старта: «3 место из 27 · 42:15 · +3:40 · М21». У DNF / DSQ —
     * статус, у участника вне конкурса — «Вне конкурса», без результата — «Нет результата».
     */
    fun resultLine(summary: RaceResultSummary): String {
        val time = summary.totalTimeSeconds?.takeIf { it > 0 }?.let { formatTime(it + summary.penaltySeconds) }
        val parts = mutableListOf<String>()
        when (summary.status) {
            null -> parts += "Нет результата"
            RaceResultStatus.DNF -> parts += "Сошёл с дистанции"
            RaceResultStatus.DSQ -> parts += "Снят"
            RaceResultStatus.DNS -> parts += "Не стартовал"
            RaceResultStatus.OVERTIME -> {
                parts += "Превышено КВ"
                time?.let { parts += it }
            }
            else -> {
                when {
                    summary.isOutOfCompetition -> parts += "Вне конкурса"
                    summary.rank != null -> parts += "${summary.rank} место из ${summary.rankedCount}"
                }
                if (summary.ranksByScore && summary.totalScore != null) parts += "${summary.totalScore} очк."
                time?.let { parts += it }
                summary.gapSeconds?.takeIf { it > 0 }?.let { parts += "+" + formatTime(it) }
            }
        }
        parts += summary.groupName
        return parts.joinToString(SEP)
    }

    /**
     * Заметка тренировки-старта: строка результата первой строкой, ниже — текст спортсмена. Строку прошлой
     * синхронизации ([previousLine]) заменяет, текст спортсмена после неё не трогает; если строки нет в
     * начале (заметку правили), ставит её перед текстом. Не длиннее [maxLength].
     */
    fun notesWithResult(currentNotes: String?, previousLine: String?, newLine: String, maxLength: Int): String {
        val current = currentNotes?.trimEnd().orEmpty()
        val rest = when {
            current.isEmpty() -> ""
            previousLine != null && current.startsWith(previousLine) -> current.removePrefix(previousLine).trimStart('\n', ' ')
            current.startsWith(newLine) -> current.removePrefix(newLine).trimStart('\n', ' ')
            else -> current
        }
        val combined = if (rest.isEmpty()) newLine else newLine + "\n" + rest
        return combined.take(maxLength)
    }
}
