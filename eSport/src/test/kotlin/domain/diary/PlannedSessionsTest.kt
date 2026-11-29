package com.competra.domain.diary

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class PlannedSessionsTest {

    @Test
    fun `planned date accepts only real YYYY-MM-DD days`() {
        assertEquals("2026-12-03", PlannedSessions.plannedDateOf("2026-12-03"))
        assertEquals("2028-02-29", PlannedSessions.plannedDateOf("2028-02-29"))
        assertNull(PlannedSessions.plannedDateOf("2026-02-29"))
        assertNull(PlannedSessions.plannedDateOf("2026-12-3"))
        assertNull(PlannedSessions.plannedDateOf("1764720000000"))
        assertNull(PlannedSessions.plannedDateOf("2026-12-03T00:00"))
        assertNull(PlannedSessions.plannedDateOf(null))
    }

    @Test
    fun `workout type of a plan falls back to OTHER, of a workout to null`() {
        assertEquals(WorkoutType.INTERVALS, PlannedSessions.plannedWorkoutTypeOf("INTERVALS"))
        assertEquals(WorkoutType.OTHER, PlannedSessions.plannedWorkoutTypeOf("SPRINT"))
        assertEquals(WorkoutType.OTHER, PlannedSessions.plannedWorkoutTypeOf(null))
        assertEquals(WorkoutType.STRENGTH, PlannedSessions.workoutTypeOf("STRENGTH"))
        assertNull(PlannedSessions.workoutTypeOf("SPRINT"))
    }

    @Test
    fun `rpe and target intensity stay within their scales`() {
        assertEquals(1, PlannedSessions.rpeOf(1))
        assertEquals(10, PlannedSessions.rpeOf(10))
        assertNull(PlannedSessions.rpeOf(0))
        assertNull(PlannedSessions.rpeOf(11))
        assertEquals(
            TargetIntensity(TargetIntensityType.HEART_RATE_ZONE, 5),
            PlannedSessions.targetIntensityOf("HEART_RATE_ZONE", 5)
        )
        assertNull(PlannedSessions.targetIntensityOf("HEART_RATE_ZONE", 6))
        assertEquals(TargetIntensity(TargetIntensityType.RPE, 7), PlannedSessions.targetIntensityOf("RPE", 7))
        assertNull(PlannedSessions.targetIntensityOf("RPE", null))
        assertNull(PlannedSessions.targetIntensityOf("PACE", 5))
    }

    @Test
    fun `targets and texts are trimmed to plausible values`() {
        assertNull(PlannedSessions.targetDurationOf(0))
        assertNull(PlannedSessions.targetDurationOf(24 * 3600 + 1))
        assertEquals(3600, PlannedSessions.targetDurationOf(3600))
        assertNull(PlannedSessions.targetDistanceOf(-5))
        assertNull(PlannedSessions.titleOf("   "))
        assertEquals("3×10′ Z4", PlannedSessions.titleOf("  3×10′ Z4 "))
        assertEquals(200, PlannedSessions.titleOf("a".repeat(500))?.length)
    }
}
