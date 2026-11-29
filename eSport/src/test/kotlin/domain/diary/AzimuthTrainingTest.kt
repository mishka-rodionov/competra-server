package com.competra.domain.diary

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AzimuthTrainingTest {

    @Test
    fun `unknown training kind falls back to regular`() {
        assertEquals(TrainingKind.AZIMUTH, AzimuthTraining.trainingKindOf("AZIMUTH"))
        assertEquals(TrainingKind.REGULAR, AzimuthTraining.trainingKindOf(null))
        assertEquals(TrainingKind.REGULAR, AzimuthTraining.trainingKindOf("azimuth"))
    }

    @Test
    fun `corridor half width is clamped to the app range`() {
        assertEquals(10, AzimuthTraining.corridorHalfWidthOf(3))
        assertEquals(20, AzimuthTraining.corridorHalfWidthOf(20))
        assertEquals(50, AzimuthTraining.corridorHalfWidthOf(500))
        assertNull(AzimuthTraining.corridorHalfWidthOf(null))
    }

    @Test
    fun `mode, source and accuracy reject implausible values`() {
        assertEquals(AzimuthMode.COACH, AzimuthTraining.azimuthModeOf("COACH"))
        assertNull(AzimuthTraining.azimuthModeOf("NAVIGATOR"))
        assertEquals(TrainingCourseSource.MANUAL, AzimuthTraining.courseSourceOf("SOMETHING"))
        assertNull(AzimuthTraining.medianAccuracyOf(-1.0))
        assertNull(AzimuthTraining.medianAccuracyOf(Double.NaN))
        assertEquals(4.5, AzimuthTraining.medianAccuracyOf(4.5))
    }

    @Test
    fun `point validation checks WGS84 ranges`() {
        assertTrue(AzimuthTraining.isValidPoint(55.75, 37.61))
        assertFalse(AzimuthTraining.isValidPoint(95.0, 37.61))
        assertFalse(AzimuthTraining.isValidPoint(55.75, Double.POSITIVE_INFINITY))
    }
}
