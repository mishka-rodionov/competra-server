package com.competra.domain.diary.fileimport

import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Общие с competra-android эталонные файлы (`src/test/resources/import/`, генератор — `generate.py` там же): Garmin,
 * Polar, Suunto, Coros (FIT), Strava (GPX), Polar Flow (TCX), обрезанный FIT и маршрут без времени. Ожидания посчитаны
 * генератором независимо по правилам спеки; телефонный парсер проверяется на тех же файлах тем же тестом.
 */
class WorkoutImportFixturesTest {

    private val root: JsonObject = JsonParser.parseString(resource("import/expectations.json").decodeToString()).asJsonObject

    private fun resource(path: String): ByteArray = javaClass.classLoader!!.getResource(path)!!.readBytes()

    private fun JsonObject.value(name: String): Any? {
        val element: JsonElement = get(name) ?: return null
        if (element.isJsonNull) return null
        val primitive = element.asJsonPrimitive
        return when {
            primitive.isBoolean -> primitive.asBoolean
            primitive.isNumber -> primitive.asLong
            else -> primitive.asString
        }
    }

    @Test
    fun `files are parsed as the generator expects`() {
        val cases = root.getAsJsonArray("cases").map { it.asJsonObject }
        assertTrue(cases.size >= 9)
        cases.forEach { case ->
            val name = case.get("name").asString
            var bytes = resource("import/" + case.get("file").asString)
            case.value("truncateTo")?.let { bytes = bytes.copyOf((it as Long).toInt()) }
            val expected = case.getAsJsonObject("expected")
            val result = WorkoutFileImporter.parse(bytes)
            val failure = expected.value("failure")
            if (failure != null) {
                assertEquals(name, WorkoutImportResult.Failure(ImportFailure.valueOf(failure as String)), result)
                return@forEach
            }
            assertTrue("$name: $result", result is WorkoutImportResult.Success)
            result as WorkoutImportResult.Success
            assertEquals(name, expected.value("format"), result.format.name)
            val workouts = expected.getAsJsonArray("workouts").map { it.asJsonObject }
            assertEquals(name, workouts.size, result.workouts.size)
            workouts.zip(result.workouts).forEachIndexed { index, (e, actual) -> check("$name #$index", e, actual) }
        }
    }

    private fun check(name: String, e: JsonObject, a: ImportedWorkout) {
        assertEquals("$name format", e.value("format"), a.format.name)
        assertEquals("$name sourceApp", e.value("sourceApp"), a.sourceApp)
        assertEquals("$name sportType", e.value("sportType"), a.sportType?.name)
        assertEquals("$name sportName", e.value("sportName"), a.sportName)
        assertEquals("$name startedAt", e.value("startedAt"), a.startedAt)
        assertEquals("$name duration", e.value("durationSeconds"), a.durationSeconds.toLong())
        assertEquals("$name elapsed", e.value("elapsedSeconds"), a.elapsedSeconds.toLong())
        assertEquals("$name distance", e.value("distanceMeters"), a.distanceMeters?.toLong())
        assertEquals("$name elevation", e.value("elevationGainMeters"), a.elevationGainMeters?.toLong())
        assertEquals("$name track count", e.value("trackPointsCount"), a.trackPointsCount.toLong())
        val track = a.trackEncoded?.split(";")
        assertEquals("$name track first", e.value("trackFirst"), track?.first())
        assertEquals("$name track last", e.value("trackLast"), track?.last())
        val hr = a.heartRateEncoded?.split(";")
        assertEquals("$name hr count", e.value("heartRateSamplesCount"), (hr?.size ?: 0).toLong())
        assertEquals("$name hr first", e.value("heartRateFirst"), hr?.first())
        assertEquals("$name avg hr", e.value("avgHeartRate"), a.avgHeartRate?.toLong())
        assertEquals("$name max hr", e.value("maxHeartRate"), a.maxHeartRate?.toLong())
        assertEquals("$name cadence", e.value("avgCadence"), a.avgCadence?.toLong())
        assertEquals("$name power", e.value("avgPowerWatts"), a.avgPowerWatts?.toLong())
        assertEquals("$name thinned", e.value("isThinned"), a.isThinned)
        val laps = e.getAsJsonArray("laps").map { it.asJsonObject }
        assertEquals("$name laps", laps.size, a.laps.size)
        laps.zip(a.laps).forEach { (el, lap) ->
            val lapName = "$name lap ${lap.lapIndex}"
            assertEquals(lapName, el.value("lapIndex"), lap.lapIndex.toLong())
            assertEquals("$lapName start", el.value("startOffsetSeconds"), lap.startOffsetSeconds.toLong())
            assertEquals("$lapName end", el.value("endOffsetSeconds"), lap.endOffsetSeconds.toLong())
            assertEquals("$lapName distance", el.value("distanceMeters"), lap.distanceMeters?.toLong())
            assertEquals("$lapName hr", el.value("avgHeartRate"), lap.avgHeartRate?.toLong())
            assertEquals("$lapName pace", el.value("avgPaceSecPerKm"), lap.avgPaceSecPerKm?.toLong())
            assertEquals("$lapName manual", el.value("isManual"), lap.isManual)
        }
    }
}
