package com.competra.domain.diary.fileimport

/**
 * FIT → тренировки: каждая сессия (`session`) — отдельная тренировка (мультиспорт), переходы T1/T2 пропускаются.
 * Точки (`record`) и круги (`lap`) относятся к сессии по времени. Файл без сессий (обрезан до записи итогов) — одна
 * тренировка по всем точкам. Длительность — `total_timer_time` (время без пауз), полное время — `total_elapsed_time`.
 *
 * Номера полей — профиль FIT SDK: `file_id` (0 type, 1 manufacturer), `session` (2 start_time, 5 sport, 6 sub_sport,
 * 7 total_elapsed_time, 8 total_timer_time, 9 total_distance, 18 avg_cadence, 20 avg_power, 22 total_ascent,
 * 110 sport_profile_name), `lap` (2 start_time, 8 total_timer_time, 9 total_distance, 15 avg_heart_rate,
 * 24 lap_trigger, 25 sport), `record` (0/1 position_lat/long, 2 altitude, 3 heart_rate, 4 cadence, 5 distance,
 * 7 power, 78 enhanced_altitude).
 */
internal object FitWorkoutParser {

    private const val FILE_TYPE_ACTIVITY = 4L
    private const val FILE_TYPE_COURSE = 6L
    private const val LAP_TRIGGER_MANUAL = 0L
    private const val SEMICIRCLES_TO_DEGREES = 180.0 / 2147483648.0

    private class Session(
        val startMs: Long,
        val endMs: Long,
        val sport: Int?,
        val subSport: Int?,
        val elapsedSeconds: Double?,
        val timerSeconds: Double?,
        val distanceMeters: Double?,
        val ascentMeters: Double?,
        val avgCadence: Int?,
        val avgPower: Int?,
        val profileName: String?
    )

    private class Lap(val raw: RawLap, val sport: Int?)

    fun parse(bytes: ByteArray): WorkoutImportResult {
        var fileType: Long? = null
        var manufacturer: Int? = null
        val sessions = ArrayList<Session>()
        val laps = ArrayList<Lap>()
        val points = ArrayList<RawPoint>()

        val decoded = runCatching {
            FitDecoder.decode(
                bytes,
                setOf(FitDecoder.MESSAGE_FILE_ID, FitDecoder.MESSAGE_SESSION, FitDecoder.MESSAGE_LAP, FitDecoder.MESSAGE_RECORD)
            ) { m ->
                when (m.global) {
                    FitDecoder.MESSAGE_FILE_ID -> {
                        if (fileType == null) fileType = m.long(0)
                        if (manufacturer == null) manufacturer = m.int(1)
                    }
                    FitDecoder.MESSAGE_SESSION -> session(m)?.let { sessions += it }
                    FitDecoder.MESSAGE_LAP -> lap(m)?.let { laps += it }
                    FitDecoder.MESSAGE_RECORD -> record(m)?.let { points += it }
                }
            }
        }.getOrElse { return WorkoutImportResult.Failure(ImportFailure.CORRUPTED) }
        if (!decoded) return WorkoutImportResult.Failure(ImportFailure.CORRUPTED)

        if (fileType == FILE_TYPE_COURSE) return WorkoutImportResult.Failure(ImportFailure.NO_TIME)
        if (fileType != null && fileType != FILE_TYPE_ACTIVITY) return WorkoutImportResult.Failure(ImportFailure.NO_ACTIVITY)

        val sourceApp = ImportMapping.fitManufacturer(manufacturer)
        val activities = if (sessions.isEmpty()) {
            if (points.isEmpty()) return WorkoutImportResult.Failure(ImportFailure.NO_ACTIVITY)
            val sport = laps.firstNotNullOfOrNull { it.sport }
            if (sport == ImportMapping.FIT_SPORT_TRANSITION) emptyList() else listOf(
                RawActivity(
                    format = ImportFormat.FIT,
                    sourceApp = sourceApp,
                    sportType = ImportMapping.sportType(ImportMapping.fitSportName(sport, null)),
                    sportName = ImportMapping.fitSportName(sport, null),
                    startMs = null,
                    points = points,
                    laps = laps.map { it.raw }
                )
            )
        } else {
            // Сессия владеет точками от своего начала до конца, но не дальше начала следующей (включая переходы):
            // точка на стыке не попадает в две тренировки.
            val ordered = sessions.sortedBy { it.startMs }
            ordered.mapIndexedNotNull { index, s ->
                if (s.sport == ImportMapping.FIT_SPORT_TRANSITION) return@mapIndexedNotNull null
                val upper = ordered.getOrNull(index + 1)?.let { minOf(s.endMs, it.startMs - 1) } ?: s.endMs
                val name = ImportMapping.fitSportName(s.sport, s.subSport)
                RawActivity(
                    format = ImportFormat.FIT,
                    sourceApp = sourceApp,
                    sportType = ImportMapping.sportType(name, s.profileName),
                    sportName = name,
                    startMs = s.startMs,
                    elapsedSeconds = s.elapsedSeconds,
                    timerSeconds = s.timerSeconds,
                    distanceMeters = s.distanceMeters,
                    ascentMeters = s.ascentMeters,
                    avgCadence = s.avgCadence,
                    avgPower = s.avgPower,
                    points = points.filter { it.timeMs in s.startMs..upper },
                    laps = laps.filter { it.raw.startMs in s.startMs..upper }.map { it.raw }
                )
            }
        }
        val workouts = activities.mapNotNull { ImportedWorkoutBuilder.build(it, bytes.size.toLong()) }
        if (workouts.isEmpty()) return WorkoutImportResult.Failure(ImportFailure.NO_ACTIVITY)
        return WorkoutImportResult.Success(ImportFormat.FIT, workouts.sortedBy { it.startedAt })
    }

    private fun session(m: FitDecoder.Message): Session? {
        val startMs = m.long(2)?.let(FitDecoder::toUnixMs) ?: m.long(FitDecoder.FIELD_TIMESTAMP)?.let(FitDecoder::toUnixMs) ?: return null
        val elapsed = m.long(7)?.let { it / 1000.0 }
        val endMs = elapsed?.let { startMs + (it * 1000).toLong() }
            ?: m.long(FitDecoder.FIELD_TIMESTAMP)?.let(FitDecoder::toUnixMs)
            ?: startMs
        return Session(
            startMs = startMs,
            endMs = maxOf(endMs, m.long(FitDecoder.FIELD_TIMESTAMP)?.let(FitDecoder::toUnixMs) ?: endMs),
            sport = m.int(5),
            subSport = m.int(6),
            elapsedSeconds = elapsed,
            timerSeconds = m.long(8)?.let { it / 1000.0 },
            distanceMeters = m.long(9)?.let { it / 100.0 },
            ascentMeters = m.long(22)?.toDouble(),
            avgCadence = m.int(18),
            avgPower = m.int(20),
            profileName = m.string(110)
        )
    }

    private fun lap(m: FitDecoder.Message): Lap? {
        val startMs = m.long(2)?.let(FitDecoder::toUnixMs) ?: return null
        return Lap(
            raw = RawLap(
                startMs = startMs,
                endMs = m.long(FitDecoder.FIELD_TIMESTAMP)?.let(FitDecoder::toUnixMs),
                timerSeconds = m.long(8)?.let { it / 1000.0 },
                distanceMeters = m.long(9)?.let { it / 100.0 },
                avgHeartRate = m.int(15),
                isManual = m.long(24) == LAP_TRIGGER_MANUAL
            ),
            sport = m.int(25)
        )
    }

    private fun record(m: FitDecoder.Message): RawPoint? {
        val timeMs = m.long(FitDecoder.FIELD_TIMESTAMP)?.let(FitDecoder::toUnixMs) ?: return null
        val altitude = (m.long(78) ?: m.long(2))?.let { it / 5.0 - 500.0 }
        return RawPoint(
            timeMs = timeMs,
            lat = m.long(0)?.let { it * SEMICIRCLES_TO_DEGREES },
            lon = m.long(1)?.let { it * SEMICIRCLES_TO_DEGREES },
            altitude = altitude,
            heartRate = m.int(3),
            cadence = m.int(4),
            power = m.int(7),
            distance = m.long(5)?.let { it / 100.0 }
        )
    }
}
