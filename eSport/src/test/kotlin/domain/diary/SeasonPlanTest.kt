package com.competra.domain.diary

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SeasonPlanTest {

    @Test
    fun `block dates snap to whole ISO weeks, 1 to 8 weeks`() {
        // Ср 4 ноября 2026 — пт 27 ноября → пн 2 ноября — вс 29 ноября, 4 недели.
        assertEquals(BlockWeeks("2026-11-02", "2026-11-29", 4), SeasonPlan.blockWeeksOf("2026-11-04", "2026-11-27"))
        assertEquals(1, SeasonPlan.blockWeeksOf("2026-11-02", "2026-11-02")?.weeksCount)
        assertNull(SeasonPlan.blockWeeksOf("2026-11-02", "2027-01-10"), "9 недель")
        assertNull(SeasonPlan.blockWeeksOf("2026-11-10", "2026-11-02"))
        assertNull(SeasonPlan.blockWeeksOf("2026-11-2", "2026-11-29"))
    }

    @Test
    fun `season dates and zone share are validated`() {
        assertEquals("2026-11-01" to "2027-10-31", SeasonPlan.seasonDatesOf("2026-11-01", "2027-10-31"))
        assertNull(SeasonPlan.seasonDatesOf("2027-10-31", "2026-11-01"))
        assertNull(SeasonPlan.seasonDatesOf("2026-11-01", "2030-10-31"))
        assertEquals(listOf(80, 10, 5, 3, 2), SeasonPlan.zoneShareOf(listOf(80, 10, 5, 3, 2)))
        assertNull(SeasonPlan.zoneShareOf(listOf(80, 20)))
        assertNull(SeasonPlan.zoneShareOf(listOf(80, 10, 5, 3, 3)))
        assertEquals("[80,10,5,3,2]", SeasonPlan.zoneShareToJson(listOf(80, 10, 5, 3, 2)))
        assertEquals(listOf(80, 10, 5, 3, 2), SeasonPlan.zoneShareFromJson("[80, 10, 5, 3, 2]"))
        assertNull(SeasonPlan.zoneShareFromJson("[x]"))
        assertEquals(TrainingPhase.PEAK, SeasonPlan.phaseOf("PEAK"))
        assertNull(SeasonPlan.phaseOf("TAPER"))
    }
}
