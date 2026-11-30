package com.competra.domain.diary

import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RaceDiaryTest {

    private val irkutsk = ZoneId.of("Asia/Irkutsk")

    private fun summary(
        status: String? = RaceResultStatus.FINISHED,
        rank: Int? = 3,
        time: Long? = 2535,
        gap: Long? = 220,
        outOfCompetition: Boolean = false
    ) = RaceResultSummary(status, rank, 27, time, 0, gap, null, false, outOfCompetition, "М21")

    @Test
    fun `result line as in the spec`() {
        assertEquals("3 место из 27 · 42:15 · +3:40 · М21", RaceDiary.resultLine(summary()))
        assertEquals("1 место из 27 · 1:02:15 · М21", RaceDiary.resultLine(summary(rank = 1, time = 3735, gap = 0)))
        assertEquals("Снят · М21", RaceDiary.resultLine(summary(status = RaceResultStatus.DSQ)))
        assertEquals("Сошёл с дистанции · М21", RaceDiary.resultLine(summary(status = RaceResultStatus.DNF)))
        assertEquals("Вне конкурса · 42:15 · М21", RaceDiary.resultLine(summary(rank = null, gap = null, outOfCompetition = true)))
        assertEquals("Нет результата · М21", RaceDiary.resultLine(summary(status = null)))
    }

    @Test
    fun `race days are taken in the competition zone and capped at seven`() {
        // 31 мая 20:00 UTC — уже 1 июня в Иркутске.
        val start = LocalDate.parse("2027-05-31").atTime(20, 0).atZone(ZoneId.of("UTC")).toInstant().toEpochMilli()
        assertEquals(listOf(LocalDate.parse("2027-06-01")), RaceDiary.raceDays(start, null, irkutsk))
        val end = start + 2 * 86_400_000L
        assertEquals(3, RaceDiary.raceDays(start, end, irkutsk).size)
        assertEquals(7, RaceDiary.raceDays(start, start + 20 * 86_400_000L, irkutsk).size)
        assertEquals(1, RaceDiary.raceDays(start, start - 86_400_000L, irkutsk).size)
    }

    @Test
    fun `start time prefers the station, then the protocol, then the competition start`() {
        val competition = 1_800_000_000_000L
        assertEquals(competition + 600_000, RaceDiary.raceStartMs(competition + 600_000, competition + 300_000, competition))
        assertEquals(competition + 300_000, RaceDiary.raceStartMs(null, competition + 300_000, competition))
        assertEquals(competition, RaceDiary.raceStartMs(null, 0, competition))
        // Небольшое значение — смещение от начала соревнования.
        assertEquals(competition + 120_000, RaceDiary.raceStartMs(120_000, null, competition))
    }

    @Test
    fun `duration falls back to the finish read for DNF`() {
        assertEquals(2535, RaceDiary.raceDurationSeconds(2535, 0, null))
        assertEquals(1800, RaceDiary.raceDurationSeconds(null, 1_000_000L, 1_000_000L + 1_800_000L))
        assertNull(RaceDiary.raceDurationSeconds(null, 1_000_000L, null))
    }

    @Test
    fun `overlap window is start minus 30 minutes to finish plus 30 minutes`() {
        val start = 10_000_000L
        assertTrue(RaceDiary.overlapsRace(start - 25 * 60_000L, 10 * 60, start, 2400))
        assertTrue(RaceDiary.overlapsRace(start + 2400_000L + 29 * 60_000L, 600, start, 2400))
        assertFalse(RaceDiary.overlapsRace(start - 3 * 3600_000L, 3600, start, 2400))
        assertFalse(RaceDiary.overlapsRace(start + 2400_000L + 31 * 60_000L, 600, start, 2400))
    }

    @Test
    fun `result line replaces the previous one and keeps the athlete text`() {
        val old = "5 место из 27 · 45:00 · М21"
        val new = "3 место из 27 · 42:15 · М21"
        assertEquals(new, RaceDiary.notesWithResult(null, null, new, 1000))
        assertEquals("$new\nНоги не бежали", RaceDiary.notesWithResult("$old\nНоги не бежали", old, new, 1000))
        assertEquals("$new\nЗаписал телефоном", RaceDiary.notesWithResult("Записал телефоном", null, new, 1000))
        assertEquals("$new\nправка", RaceDiary.notesWithResult("$new\nправка", new, new, 1000))
    }

    @Test
    fun `clients cannot claim the competition source, DNS earns no workout`() {
        assertEquals(WorkoutSource.APP, RaceDiary.clientSourceOf("APP"))
        assertNull(RaceDiary.clientSourceOf("COMPETITION"))
        assertNull(RaceDiary.clientSourceOf("GARMIN"))
        assertFalse(RaceDiary.earnsWorkout(RaceResultStatus.DNS))
        assertFalse(RaceDiary.earnsWorkout(null))
        assertTrue(RaceDiary.earnsWorkout(RaceResultStatus.DSQ))
    }
}
