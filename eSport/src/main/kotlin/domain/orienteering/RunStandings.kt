package com.competra.domain.orienteering

/**
 * Результат участника в одном заходе — вход для [computeRunTotals].
 *
 * @property totalTime чистое время захода в секундах (финиш − старт); null — времени нет.
 * @property penaltyTime штраф за ошибки в секундах.
 */
data class RunResultEntry(
    val participantId: String,
    val runId: String,
    val status: String,
    val totalTime: Long?,
    val penaltyTime: Long
)

/**
 * Итог участника по зачётным заходам группы.
 *
 * @property status FINISHED — все зачётные заходы финишированы; иначе «худший» статус (см. [aggregateRunStatus]).
 * @property totalSeconds сумма (время + штраф) финишированных зачётных заходов; null — ни одного.
 * @property rank место; только у FINISHED и не вне конкурса.
 * @property finishedRuns сколько зачётных заходов финишировано.
 */
data class RunTotal(
    val participantId: String,
    val status: String,
    val totalSeconds: Long?,
    val rank: Int?,
    val finishedRuns: Int
)

private const val FINISHED = "FINISHED"

/**
 * Итог соревнования с заходами (docs/specs/labyrinth.md, «Итог») для участников одной группы:
 *
 * ```
 * итог = Σ (totalTime + penaltyTime) по зачётным заходам
 * ```
 *
 * - Место — только у тех, кто во **всех** зачётных заходах группы FINISHED, и не вне конкурса.
 * - Равные суммы делят место ([competitionRanks]: 1, 1, 3).
 * - Порядок вывода: сначала с местом (по месту), затем вне конкурса и без места — по числу
 *   финишированных заходов (больше — выше) и сумме.
 *
 * Чистая функция; порт — в Android (`:domain`, `RunTotals.kt`) и вебе (`src/lib/runTotals.ts`):
 * меняешь здесь, поменяй и там.
 *
 * @param countedRunIds зачётные заходы, в которых бежит группа (есть дистанция в сетке).
 * @param participantIds участники группы (без результатов тоже — им DNS).
 * @param results результаты группы по заходам; результаты незачётных заходов игнорируются.
 * @param outOfCompetition участники вне конкурса.
 */
fun computeRunTotals(
    countedRunIds: List<String>,
    participantIds: List<String>,
    results: List<RunResultEntry>,
    outOfCompetition: Set<String> = emptySet()
): List<RunTotal> {
    val counted = countedRunIds.toSet()
    val byParticipant = results.filter { it.runId in counted }.groupBy { it.participantId }
    val allParticipants = (participantIds + byParticipant.keys).distinct()

    val raw = allParticipants.map { participantId ->
        val own = byParticipant[participantId].orEmpty().associateBy { it.runId }
        val statuses = countedRunIds.map { own[it]?.status }
        val finished = own.values.filter { it.status == FINISHED && it.totalTime != null }
        RunTotal(
            participantId = participantId,
            status = if (countedRunIds.isEmpty()) "DNS" else aggregateRunStatus(statuses),
            totalSeconds = finished.takeIf { it.isNotEmpty() }?.sumOf { it.totalTime!! + it.penaltyTime },
            rank = null,
            finishedRuns = finished.size
        )
    }

    val (rankable, others) = raw.partition {
        it.status == FINISHED && it.totalSeconds != null && it.participantId !in outOfCompetition
    }
    val sorted = rankable.sortedBy { it.totalSeconds }
    val ranks = competitionRanks(sorted.map { it.totalSeconds })
    val ranked = sorted.mapIndexed { index, total -> total.copy(rank = ranks[index]) }
    val rest = others.sortedWith(
        compareByDescending<RunTotal> { it.status == FINISHED }
            .thenByDescending { it.finishedRuns }
            .thenBy(nullsLast()) { it.totalSeconds }
    )
    return ranked + rest
}

/**
 * «Худший» статус по зачётным заходам (null — результата в заходе нет):
 * все FINISHED → FINISHED; есть DSQ → DSQ; есть OVERTIME → OVERTIME; ни одного захода не начато
 * (нет результата, DNS, REGISTERED) → DNS; иначе (часть пройдена, DNF, STARTED) → DNF.
 */
fun aggregateRunStatus(statuses: List<String?>): String = when {
    statuses.isNotEmpty() && statuses.all { it == FINISHED } -> FINISHED
    statuses.any { it == "DSQ" } -> "DSQ"
    statuses.any { it == "OVERTIME" } -> "OVERTIME"
    statuses.all { it == null || it == "DNS" || it == "REGISTERED" } -> "DNS"
    else -> "DNF"
}
