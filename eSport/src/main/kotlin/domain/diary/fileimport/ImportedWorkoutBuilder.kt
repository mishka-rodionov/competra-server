package com.competra.domain.diary.fileimport

import com.competra.domain.diary.HeartRateCodec
import com.competra.tracking.TrackCodec
import com.competra.tracking.TrackPoint
import com.competra.domain.diary.HeartRateSample
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Пороги импорта (спека `training-plan-stages-3-4.md`, раздел 6.4) — в одном месте, копия в competra-android. */
object ImportDefaults {
    /** Файл больше этого прореживается до одной точки в секунду; столько же — предел загрузки на сервер. */
    const val MAX_FILE_BYTES: Long = 20L * 1024 * 1024

    /** Больше точек — прореживание до одной в секунду. */
    const val MAX_POINTS = 200_000

    /** Разрыв между точками GPX длиннее этого — пауза (в GPX нет таймера часов). */
    const val PAUSE_GAP_SECONDS = 30

    /** Подъём меньше этого — шум высотомера, в набор не идёт. */
    const val ELEVATION_NOISE_METERS = 3.0

    /** Меньше кругов не сохраняется: один круг повторяет итог тренировки. */
    const val MIN_LAPS = 2

    /** Дубль: начало в пределах ±3 минут. */
    const val DUPLICATE_START_TOLERANCE_MS: Long = 3 * 60_000L

    /** Дубль: длительность в пределах ±10 %. */
    const val DUPLICATE_DURATION_TOLERANCE = 0.10

    /** Дубль тренировки-старта: пересечение с окном «старт − 30 мин … финиш + 30 мин» (как раздел 5.2). */
    const val RACE_WINDOW_MS: Long = 30 * 60_000L
}

/** Точка из файла: время обязательно, остальное — что записано. */
internal data class RawPoint(
    val timeMs: Long,
    val lat: Double? = null,
    val lon: Double? = null,
    val altitude: Double? = null,
    val heartRate: Int? = null,
    val cadence: Int? = null,
    val power: Int? = null,
    val distance: Double? = null
)

/** Круг из файла. */
internal data class RawLap(
    val startMs: Long,
    val endMs: Long? = null,
    val timerSeconds: Double? = null,
    val distanceMeters: Double? = null,
    val avgHeartRate: Int? = null,
    val isManual: Boolean = false
)

/** Сессия из файла до общих правил: итоги, которые файл даёт сам (`null` — посчитать по точкам), точки и круги. */
internal data class RawActivity(
    val format: ImportFormat,
    val sourceApp: String?,
    val sportType: SportType?,
    val sportName: String?,
    val startMs: Long?,
    val elapsedSeconds: Double? = null,
    val timerSeconds: Double? = null,
    val distanceMeters: Double? = null,
    val ascentMeters: Double? = null,
    val avgCadence: Int? = null,
    val avgPower: Int? = null,
    val points: List<RawPoint>,
    val laps: List<RawLap> = emptyList()
)

/** Общие для FIT, GPX и TCX правила: прореживание, трек, пульс, длительность без пауз, дистанция, набор, круги. */
internal object ImportedWorkoutBuilder {

    /** `null` — в сессии нет ни времени, ни данных. */
    fun build(raw: RawActivity, fileSizeBytes: Long): ImportedWorkout? {
        val sorted = raw.points.sortedBy { it.timeMs }
        val startMs = raw.startMs ?: sorted.firstOrNull()?.timeMs ?: return null
        val inSession = sorted.filter { it.timeMs >= startMs }
        val thinned = fileSizeBytes > ImportDefaults.MAX_FILE_BYTES || inSession.size > ImportDefaults.MAX_POINTS
        val points = if (thinned) onePerSecond(inSession, startMs) else inSession

        val track = points.filter { it.hasPosition() }.map { TrackPoint(t = it.timeMs, lat = it.lat!!, lon = it.lon!!) }
        val heartRate = heartRateSamples(points, startMs)

        val lastMs = points.lastOrNull()?.timeMs
        val elapsed = raw.elapsedSeconds?.takeIf { it > 0 } ?: lastMs?.let { (it - startMs) / 1000.0 } ?: 0.0
        val timer = raw.timerSeconds?.takeIf { it > 0 } ?: (elapsed - pauseSeconds(points)).coerceAtLeast(0.0)
        if (elapsed <= 0.0 && timer <= 0.0) return null

        val distance = raw.distanceMeters?.takeIf { it > 0 }
            ?: points.mapNotNull { it.distance }.maxOrNull()?.takeIf { it > 0 }
            ?: trackLength(track).takeIf { it > 0 }
        val ascent = raw.ascentMeters ?: elevationGain(points.mapNotNull { it.altitude })
        val aggregates = HeartRateCodec.aggregates(heartRate)
        val cadence = raw.avgCadence ?: points.mapNotNull { it.cadence }.filter { it > 0 }.averageRounded()
        val power = raw.avgPower ?: points.mapNotNull { it.power }.averageRounded()

        return ImportedWorkout(
            format = raw.format,
            sourceApp = raw.sourceApp,
            sportType = raw.sportType,
            sportName = raw.sportName,
            startedAt = startMs,
            durationSeconds = round(timer),
            elapsedSeconds = round(maxOf(elapsed, timer)),
            distanceMeters = distance?.let { round(it) },
            elevationGainMeters = ascent?.let { round(it) },
            trackEncoded = track.takeIf { it.isNotEmpty() }?.let { TrackCodec.encode(startMs, it) },
            trackPointsCount = track.size,
            heartRateEncoded = heartRate.takeIf { it.isNotEmpty() }?.let { HeartRateCodec.encode(startMs, it) },
            avgHeartRate = aggregates?.avgBpm,
            maxHeartRate = aggregates?.maxBpm,
            avgCadence = cadence,
            avgPowerWatts = power,
            laps = laps(raw.laps, startMs, lastMs, heartRate),
            isThinned = thinned
        )
    }

    private fun RawPoint.hasPosition(): Boolean {
        val la = lat ?: return false
        val lo = lon ?: return false
        if (la.isNaN() || lo.isNaN()) return false
        if (la == 0.0 && lo == 0.0) return false
        return la in -90.0..90.0 && lo in -180.0..180.0
    }

    /** Первая точка каждой секунды от начала. */
    private fun onePerSecond(points: List<RawPoint>, startMs: Long): List<RawPoint> {
        val result = ArrayList<RawPoint>()
        var lastSecond = Long.MIN_VALUE
        for (point in points) {
            val second = Math.floorDiv(point.timeMs - startMs, 1000L)
            if (second != lastSecond) {
                result += point
                lastSecond = second
            }
        }
        return result
    }

    /** Отсчёты пульса — по одному в секунду (последний за секунду, как `HeartRateSampler`), вне 25–240 — шум. */
    private fun heartRateSamples(points: List<RawPoint>, startMs: Long): List<HeartRateSample> {
        val result = ArrayList<HeartRateSample>()
        var lastSecond = Long.MIN_VALUE
        for (point in points) {
            val bpm = point.heartRate ?: continue
            if (bpm !in HeartRateCodec.MIN_VALID_BPM..HeartRateCodec.MAX_VALID_BPM) continue
            val second = Math.floorDiv(point.timeMs - startMs, 1000L)
            val sample = HeartRateSample(timestampMs = point.timeMs, bpm = bpm)
            if (second == lastSecond) result[result.lastIndex] = sample else result += sample
            lastSecond = second
        }
        return result
    }

    /** Сумма разрывов между соседними точками длиннее [ImportDefaults.PAUSE_GAP_SECONDS]. */
    private fun pauseSeconds(points: List<RawPoint>): Double {
        var pauses = 0.0
        for (i in 1 until points.size) {
            val gap = (points[i].timeMs - points[i - 1].timeMs) / 1000.0
            if (gap > ImportDefaults.PAUSE_GAP_SECONDS) pauses += gap
        }
        return pauses
    }

    /** Набор высоты с порогом шума: подъём засчитывается, когда высота выше последнего минимума на порог. */
    internal fun elevationGain(altitudes: List<Double>): Double? {
        if (altitudes.size < 2) return null
        var reference = altitudes.first()
        var gain = 0.0
        for (i in 1 until altitudes.size) {
            val altitude = altitudes[i]
            if (altitude < reference) {
                reference = altitude
            } else if (altitude - reference >= ImportDefaults.ELEVATION_NOISE_METERS) {
                gain += altitude - reference
                reference = altitude
            }
        }
        return gain
    }

    /** Длина трека по большим кругам, м. */
    internal fun trackLength(track: List<TrackPoint>): Double {
        var total = 0.0
        for (i in 1 until track.size) total += haversine(track[i - 1], track[i])
        return total
    }

    private fun haversine(a: TrackPoint, b: TrackPoint): Double {
        val lat1 = Math.toRadians(a.lat)
        val lat2 = Math.toRadians(b.lat)
        val dLat = lat2 - lat1
        val dLon = Math.toRadians(b.lon - a.lon)
        val h = sin(dLat / 2) * sin(dLat / 2) + cos(lat1) * cos(lat2) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * EARTH_RADIUS_M * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    private fun laps(raw: List<RawLap>, startMs: Long, lastMs: Long?, heartRate: List<HeartRateSample>): List<WorkoutLap> {
        if (raw.size < ImportDefaults.MIN_LAPS) return emptyList()
        val sorted = raw.sortedBy { it.startMs }
        return sorted.mapIndexed { index, lap ->
            val endMs = lap.endMs
                ?: lap.timerSeconds?.let { lap.startMs + (it * 1000).toLong() }
                ?: sorted.getOrNull(index + 1)?.startMs
                ?: lastMs
                ?: lap.startMs
            val distance = lap.distanceMeters?.takeIf { it > 0 }
            val timer = lap.timerSeconds?.takeIf { it > 0 } ?: ((endMs - lap.startMs) / 1000.0)
            val avgHr = lap.avgHeartRate?.takeIf { it in HeartRateCodec.MIN_VALID_BPM..HeartRateCodec.MAX_VALID_BPM }
                ?: heartRate.filter { it.timestampMs >= lap.startMs && it.timestampMs < endMs }.map { it.bpm }.averageRounded()
            WorkoutLap(
                lapIndex = index,
                startOffsetSeconds = offsetSeconds(lap.startMs, startMs),
                endOffsetSeconds = offsetSeconds(maxOf(endMs, lap.startMs), startMs),
                distanceMeters = distance?.let { round(it) },
                avgHeartRate = avgHr,
                avgPaceSecPerKm = distance?.takeIf { timer > 0 }?.let { round(timer / (it / 1000.0)) },
                isManual = lap.isManual
            )
        }
    }

    private fun offsetSeconds(timeMs: Long, startMs: Long): Int = Math.floorDiv(timeMs - startMs, 1000L).toInt()

    private fun List<Int>.averageRounded(): Int? = if (isEmpty()) null else round(sumOf { it.toLong() }.toDouble() / size)

    /** Округление половины вверх (как в остальных расчётах дневника). */
    private fun round(value: Double): Int = Math.round(value).toInt()

    private const val EARTH_RADIUS_M = 6_371_000.0
}
