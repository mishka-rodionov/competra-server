package com.competra.domain.diary.fileimport

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Правила разбора вне эталонных файлов: формат, ошибки, прореживание, набор высоты. Те же проверки — в competra-android. */
class WorkoutFileImporterTest {

    private fun gpx(points: String, type: String = "running") = """
        <?xml version="1.0"?>
        <gpx creator="Test" version="1.1" xmlns="http://www.topografix.com/GPX/1/1"><trk><type>$type</type><trkseg>$points</trkseg></trk></gpx>
    """.trimIndent().toByteArray()

    @Test
    fun `not a workout file is unsupported`() {
        assertEquals(WorkoutImportResult.Failure(ImportFailure.UNSUPPORTED_FORMAT), WorkoutFileImporter.parse("hello".toByteArray()))
        assertEquals(WorkoutImportResult.Failure(ImportFailure.UNSUPPORTED_FORMAT), WorkoutFileImporter.parse("<kml></kml>".toByteArray()))
        assertEquals(WorkoutImportResult.Failure(ImportFailure.CORRUPTED), WorkoutFileImporter.parse(ByteArray(0)))
    }

    @Test
    fun `gpx without track points is not an activity`() {
        assertEquals(WorkoutImportResult.Failure(ImportFailure.NO_ACTIVITY), WorkoutFileImporter.parse(gpx("")))
    }

    @Test
    fun `xml with doctype is rejected without reading entities`() {
        val xxe = """<?xml version="1.0"?><!DOCTYPE gpx [<!ENTITY x SYSTEM "file:///etc/passwd">]><gpx><trk><name>&x;</name></trk></gpx>"""
        val result = WorkoutFileImporter.parse(xxe.toByteArray())
        assertTrue(result is WorkoutImportResult.Failure)
    }

    @Test
    fun `unknown sport is left for the user`() {
        val points = (0 until 10).joinToString("") { i ->
            "<trkpt lat=\"60.0${i}\" lon=\"30.0\"><time>2026-06-14T06:00:0${i}Z</time></trkpt>"
        }
        val result = WorkoutFileImporter.parse(gpx(points, type = "swimming")) as WorkoutImportResult.Success
        val workout = result.workouts.single()
        assertNull(workout.sportType)
        assertEquals("swimming", workout.sportName)
        assertEquals(9, workout.durationSeconds)
        assertEquals(10, workout.trackPointsCount)
    }

    @Test
    fun `more than 200 000 points are thinned to one per second`() {
        // 2 точки в секунду × 100 001 с = 200 002 точки.
        val start = 1_781_416_800_000L
        val points = (0 until 200_002).map { i ->
            RawPoint(timeMs = start + i * 500L, lat = 60.0 + i * 1e-6, lon = 30.0, heartRate = 120 + i % 10)
        }
        val raw = RawActivity(ImportFormat.FIT, "garmin", null, null, start, points = points)
        val workout = ImportedWorkoutBuilder.build(raw, fileSizeBytes = 1_000)!!
        assertTrue(workout.isThinned)
        assertEquals(100_001, workout.trackPointsCount)
        val offsets = workout.trackEncoded!!.split(";").map { it.substringAfterLast(':').toInt() }
        assertEquals((0..100_000).toList(), offsets)

        val small = ImportedWorkoutBuilder.build(raw.copy(points = points.take(1000)), fileSizeBytes = 1_000)!!
        assertFalse(small.isThinned)
        assertEquals(1000, small.trackPointsCount)
        // Пульс — всегда не больше отсчёта в секунду: последний за секунду.
        assertEquals(500, small.heartRateEncoded!!.split(";").size)

        val large = ImportedWorkoutBuilder.build(raw.copy(points = points.take(1000)), fileSizeBytes = ImportDefaults.MAX_FILE_BYTES + 1)!!
        assertTrue(large.isThinned)
        assertEquals(500, large.trackPointsCount)
    }

    @Test
    fun `elevation gain ignores noise below three meters`() {
        assertEquals(0.0, ImportedWorkoutBuilder.elevationGain(listOf(100.0, 102.0, 100.5, 102.5, 101.0))!!, 1e-9)
        assertEquals(10.0, ImportedWorkoutBuilder.elevationGain(listOf(100.0, 101.0, 102.0, 103.0, 106.0, 110.0, 108.0))!!, 1e-9)
        assertEquals(7.0, ImportedWorkoutBuilder.elevationGain(listOf(100.0, 95.0, 99.0, 102.0))!!, 1e-9)
        assertNull(ImportedWorkoutBuilder.elevationGain(listOf(100.0)))
    }
}
