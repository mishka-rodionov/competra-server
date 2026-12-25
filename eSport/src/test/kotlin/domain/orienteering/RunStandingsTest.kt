package com.competra.domain.orienteering

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Итог по заходам (docs/specs/labyrinth.md, «Итог»). Тот же набор — в Android `RunTotalsTest`. */
class RunStandingsTest {

    private fun r(p: String, run: String, status: String = "FINISHED", time: Long? = 100, penalty: Long = 0) =
        RunResultEntry(p, run, status, time, penalty)

    @Test
    fun `сумма времени со штрафом по зачётным заходам и места по сумме`() {
        val totals = computeRunTotals(
            countedRunIds = listOf("r1", "r2"),
            participantIds = listOf("a", "b"),
            results = listOf(
                r("a", "r1", time = 100, penalty = 30), r("a", "r2", time = 120),
                r("b", "r1", time = 110), r("b", "r2", time = 100)
            )
        )
        assertEquals(listOf("b" to 1, "a" to 2), totals.map { it.participantId to it.rank })
        assertEquals(210L, totals[0].totalSeconds)
        assertEquals(250L, totals[1].totalSeconds)
    }

    @Test
    fun `незачётный заход не входит в сумму`() {
        val totals = computeRunTotals(
            countedRunIds = listOf("r1"),
            participantIds = listOf("a"),
            results = listOf(r("a", "r1", time = 100), r("a", "warmup", time = 50))
        )
        assertEquals(100L, totals.single().totalSeconds)
        assertEquals(1, totals.single().rank)
    }

    @Test
    fun `без результата в зачётном заходе места нет, время пройденных заходов есть`() {
        val totals = computeRunTotals(
            countedRunIds = listOf("r1", "r2"),
            participantIds = listOf("a", "b"),
            results = listOf(r("a", "r1"), r("a", "r2"), r("b", "r1", time = 90))
        )
        val b = totals.single { it.participantId == "b" }
        assertEquals("DNF", b.status)
        assertNull(b.rank)
        assertEquals(90L, b.totalSeconds)
        assertEquals(1, b.finishedRuns)
    }

    @Test
    fun `худший статус - DSQ важнее OVERTIME, никого не было - DNS`() {
        assertEquals("DSQ", aggregateRunStatus(listOf("FINISHED", "OVERTIME", "DSQ")))
        assertEquals("OVERTIME", aggregateRunStatus(listOf("FINISHED", "OVERTIME", null)))
        assertEquals("DNS", aggregateRunStatus(listOf(null, "DNS")))
        assertEquals("DNF", aggregateRunStatus(listOf("FINISHED", null)))
        assertEquals("FINISHED", aggregateRunStatus(listOf("FINISHED", "FINISHED")))
    }

    @Test
    fun `равные суммы делят место, вне конкурса без места и не сдвигает`() {
        val totals = computeRunTotals(
            countedRunIds = listOf("r1"),
            participantIds = listOf("a", "b", "c", "oc"),
            results = listOf(r("a", "r1", time = 100), r("b", "r1", time = 100), r("c", "r1", time = 120), r("oc", "r1", time = 50)),
            outOfCompetition = setOf("oc")
        )
        assertEquals(listOf(1, 1, 3, null), totals.map { it.rank })
        assertEquals("oc", totals.last().participantId)
        assertEquals("FINISHED", totals.last().status)
    }

    @Test
    fun `участник без результатов - DNS, группа без зачётных заходов - без мест`() {
        val totals = computeRunTotals(listOf("r1"), listOf("a"), emptyList())
        assertEquals("DNS", totals.single().status)
        assertNull(totals.single().totalSeconds)
        val none = computeRunTotals(emptyList(), listOf("a"), listOf(r("a", "r1")))
        assertNull(none.single().rank)
    }
}
