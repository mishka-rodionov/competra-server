package com.competra.domain.diary.fileimport

import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import javax.xml.parsers.SAXParserFactory

/**
 * Потоковый разбор GPX и TCX (SAX: есть и на Android, и на JVM сервера; DOM на 20 МБ занял бы сотни мегабайт).
 * Имена элементов — без префикса пространства имён: `gpxtpx:hr`, `ns3:hr` и `hr` читаются одинаково.
 */
internal object XmlWorkoutParsers {

    /** Время ISO 8601: с `Z`, со смещением или без пояса (тогда UTC). `null` — не разобрать. */
    fun parseTime(text: String?): Long? {
        val value = text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        runCatching { return Instant.parse(value).toEpochMilli() }
        runCatching { return OffsetDateTime.parse(value).toInstant().toEpochMilli() }
        runCatching { return LocalDateTime.parse(value).toInstant(ZoneOffset.UTC).toEpochMilli() }
        return null
    }

    /** Корневой элемент XML: `gpx` / `TrainingCenterDatabase` / другое; `null` — не XML. */
    fun rootElement(bytes: ByteArray): String? {
        var root: String? = null
        val stop = RuntimeException("root")
        try {
            parse(bytes, object : PathHandler() {
                override fun start(name: String, attributes: Attributes) {
                    root = name
                    throw stop
                }
            })
        } catch (e: Exception) {
            if (e !== stop && root == null) return null
        }
        return root
    }

    /** Разбор с отключёнными внешними сущностями и DOCTYPE (XXE): файл приходит от пользователя. */
    fun parse(bytes: ByteArray, handler: DefaultHandler) {
        val factory = SAXParserFactory.newInstance().apply { isNamespaceAware = true }
        listOf(
            "http://apache.org/xml/features/disallow-doctype-decl" to true,
            "http://xml.org/sax/features/external-general-entities" to false,
            "http://xml.org/sax/features/external-parameter-entities" to false
        ).forEach { (feature, value) -> runCatching { factory.setFeature(feature, value) } }
        factory.newSAXParser().parse(ByteArrayInputStream(bytes), handler)
    }

    /** SAX-обработчик со стеком имён элементов и текстом текущего элемента. */
    abstract class PathHandler : DefaultHandler() {
        protected val path = ArrayList<String>()
        private val text = StringBuilder()

        final override fun startElement(uri: String?, localName: String?, qName: String?, attributes: Attributes) {
            val name = localName?.takeIf { it.isNotEmpty() } ?: qName.orEmpty().substringAfter(':')
            path += name
            text.setLength(0)
            start(name, attributes)
        }

        final override fun endElement(uri: String?, localName: String?, qName: String?) {
            val name = path.removeAt(path.lastIndex)
            end(name, text.toString().trim())
            text.setLength(0)
        }

        final override fun characters(ch: CharArray, start: Int, length: Int) {
            text.append(ch, start, length)
        }

        /** Родитель текущего элемента (при [end] — родитель закрываемого). */
        protected fun parent(): String? = path.lastOrNull()

        /** Элемент вложен (на любой глубине) в [name]. */
        protected fun inside(name: String): Boolean = path.contains(name)

        open fun start(name: String, attributes: Attributes) = Unit
        open fun end(name: String, text: String) = Unit
    }
}

/**
 * GPX 1.0 / 1.1 → одна тренировка: все `<trkpt>` всех `<trk>` по времени. Пульс и каденс — расширения
 * `TrackPointExtension` (Garmin, Strava: `hr`, `cad`), мощность — `<power>` (Strava) или `PowerInWatts`. Кругов в GPX
 * нет. Пауз в GPX тоже нет — разрыв между точками длиннее 30 с считается паузой. Файл только с `<rte>` / `<wpt>` или
 * без `<time>` у точек — маршрут, а не тренировка.
 */
internal object GpxWorkoutParser {

    fun parse(bytes: ByteArray): WorkoutImportResult {
        var creator: String? = null
        var type: String? = null
        var sawTrackPoint = false
        var sawRoutePoint = false
        val points = ArrayList<RawPoint>()

        val handler = object : XmlWorkoutParsers.PathHandler() {
            var lat: Double? = null
            var lon: Double? = null
            var ele: Double? = null
            var time: Long? = null
            var hr: Int? = null
            var cad: Int? = null
            var power: Int? = null

            override fun start(name: String, attributes: Attributes) {
                when (name) {
                    "gpx" -> creator = attributes.getValue("creator")
                    "trkpt" -> {
                        sawTrackPoint = true
                        lat = attributes.getValue("lat")?.trim()?.toDoubleOrNull()
                        lon = attributes.getValue("lon")?.trim()?.toDoubleOrNull()
                        ele = null; time = null; hr = null; cad = null; power = null
                    }
                    "rtept", "wpt" -> sawRoutePoint = true
                }
            }

            override fun end(name: String, text: String) {
                val inPoint = inside("trkpt")
                when {
                    name == "trkpt" -> time?.let { points += RawPoint(it, lat, lon, ele, hr, cad, power) }
                    name == "type" && parent() == "trk" && type == null -> type = text.takeIf { it.isNotEmpty() }
                    !inPoint -> Unit
                    name == "ele" -> ele = text.toDoubleOrNull()
                    name == "time" && parent() == "trkpt" -> time = XmlWorkoutParsers.parseTime(text)
                    name == "hr" || name == "heartrate" -> hr = text.toDoubleOrNull()?.let { Math.round(it).toInt() }
                    name == "cad" || name == "cadence" -> cad = text.toDoubleOrNull()?.let { Math.round(it).toInt() }
                    name == "power" || name == "PowerInWatts" -> power = text.toDoubleOrNull()?.let { Math.round(it).toInt() }
                }
            }
        }
        runCatching { XmlWorkoutParsers.parse(bytes, handler) }
            .onFailure { if (points.isEmpty()) return WorkoutImportResult.Failure(ImportFailure.CORRUPTED) }

        if (points.isEmpty()) {
            return WorkoutImportResult.Failure(if (sawTrackPoint || sawRoutePoint) ImportFailure.NO_TIME else ImportFailure.NO_ACTIVITY)
        }
        val activity = RawActivity(
            format = ImportFormat.GPX,
            sourceApp = ImportMapping.sourceAppByText(creator),
            sportType = ImportMapping.sportType(type),
            sportName = type,
            startMs = null,
            points = points
        )
        val workout = ImportedWorkoutBuilder.build(activity, bytes.size.toLong())
            ?: return WorkoutImportResult.Failure(ImportFailure.NO_ACTIVITY)
        return WorkoutImportResult.Success(ImportFormat.GPX, listOf(workout))
    }
}

/**
 * TCX (Garmin Training Center) → по тренировке на `<Activity>`. Круги — `<Lap>` (`TriggerMethod` Manual — ручной),
 * длительность — сумма `TotalTimeSeconds` кругов (время без пауз), дистанция — сумма `DistanceMeters` кругов.
 * Каденс бега — `RunCadence` в расширении `TPX`, велосипеда — `<Cadence>`, мощность — `Watts`.
 */
internal object TcxWorkoutParser {

    private class ActivityAcc(val sport: String?) {
        var id: Long? = null
        val points = ArrayList<RawPoint>()
        val laps = ArrayList<RawLap>()
        var timer = 0.0
        var hasTimer = false
        var distance = 0.0
        var hasDistance = false
    }

    fun parse(bytes: ByteArray): WorkoutImportResult {
        var creatorName: String? = null
        var authorName: String? = null
        val activities = ArrayList<ActivityAcc>()
        var sawTrackpoint = false

        val handler = object : XmlWorkoutParsers.PathHandler() {
            var activity: ActivityAcc? = null
            var lapStart: Long? = null
            var lapTimer: Double? = null
            var lapDistance: Double? = null
            var lapHr: Int? = null
            var lapManual = false
            var lapLastPoint: Long? = null

            var time: Long? = null
            var lat: Double? = null
            var lon: Double? = null
            var ele: Double? = null
            var dist: Double? = null
            var hr: Int? = null
            var cad: Int? = null
            var watts: Int? = null

            override fun start(name: String, attributes: Attributes) {
                when (name) {
                    "Activity" -> activity = ActivityAcc(attributes.getValue("Sport")?.trim()).also { activities += it }
                    "Lap" -> {
                        lapStart = XmlWorkoutParsers.parseTime(attributes.getValue("StartTime"))
                        lapTimer = null; lapDistance = null; lapHr = null; lapManual = false; lapLastPoint = null
                    }
                    "Trackpoint" -> {
                        sawTrackpoint = true
                        time = null; lat = null; lon = null; ele = null; dist = null; hr = null; cad = null; watts = null
                    }
                }
            }

            override fun end(name: String, text: String) {
                val acc = activity
                val parent = parent()
                when {
                    name == "Name" && parent == "Creator" && creatorName == null -> creatorName = text
                    name == "Name" && parent == "Author" && authorName == null -> authorName = text
                    acc == null -> Unit
                    name == "Activity" -> activity = null
                    name == "Id" && parent == "Activity" -> acc.id = XmlWorkoutParsers.parseTime(text)
                    name == "Trackpoint" -> time?.let { t ->
                        acc.points += RawPoint(t, lat, lon, ele, hr, cad, watts, dist)
                        lapLastPoint = t
                    }
                    inside("Trackpoint") -> when {
                        name == "Time" -> time = XmlWorkoutParsers.parseTime(text)
                        name == "LatitudeDegrees" -> lat = text.toDoubleOrNull()
                        name == "LongitudeDegrees" -> lon = text.toDoubleOrNull()
                        name == "AltitudeMeters" -> ele = text.toDoubleOrNull()
                        name == "DistanceMeters" -> dist = text.toDoubleOrNull()
                        name == "Value" && parent == "HeartRateBpm" -> hr = text.toDoubleOrNull()?.let { Math.round(it).toInt() }
                        name == "Cadence" || name == "RunCadence" -> cad = text.toDoubleOrNull()?.let { Math.round(it).toInt() }
                        name == "Watts" -> watts = text.toDoubleOrNull()?.let { Math.round(it).toInt() }
                    }
                    name == "Lap" -> {
                        lapStart?.let { start ->
                            acc.laps += RawLap(
                                startMs = start,
                                endMs = lapLastPoint ?: lapTimer?.let { start + (it * 1000).toLong() },
                                timerSeconds = lapTimer,
                                distanceMeters = lapDistance,
                                avgHeartRate = lapHr,
                                isManual = lapManual
                            )
                        }
                        lapTimer?.let { acc.timer += it; acc.hasTimer = true }
                        lapDistance?.let { acc.distance += it; acc.hasDistance = true }
                    }
                    parent == "Lap" && name == "TotalTimeSeconds" -> lapTimer = text.toDoubleOrNull()
                    parent == "Lap" && name == "DistanceMeters" -> lapDistance = text.toDoubleOrNull()
                    parent == "Lap" && name == "TriggerMethod" -> lapManual = text.equals("Manual", ignoreCase = true)
                    name == "Value" && parent == "AverageHeartRateBpm" && inside("Lap") ->
                        lapHr = text.toDoubleOrNull()?.let { Math.round(it).toInt() }
                }
            }
        }
        runCatching { XmlWorkoutParsers.parse(bytes, handler) }
            .onFailure { if (activities.none { it.points.isNotEmpty() || it.laps.isNotEmpty() }) return WorkoutImportResult.Failure(ImportFailure.CORRUPTED) }

        val sourceApp = ImportMapping.sourceAppByText(creatorName) ?: ImportMapping.sourceAppByText(authorName)
        val workouts = activities.mapNotNull { acc ->
            val start = acc.laps.minOfOrNull { it.startMs } ?: acc.id ?: acc.points.minOfOrNull { it.timeMs } ?: return@mapNotNull null
            val name = acc.sport?.lowercase()?.takeIf { it.isNotEmpty() }
            val lastPoint = acc.points.maxOfOrNull { it.timeMs }
            ImportedWorkoutBuilder.build(
                RawActivity(
                    format = ImportFormat.TCX,
                    sourceApp = sourceApp,
                    sportType = ImportMapping.sportType(name),
                    sportName = name,
                    startMs = start,
                    elapsedSeconds = lastPoint?.let { (it - start) / 1000.0 },
                    timerSeconds = acc.timer.takeIf { acc.hasTimer },
                    distanceMeters = acc.distance.takeIf { acc.hasDistance },
                    points = acc.points,
                    laps = acc.laps
                ),
                bytes.size.toLong()
            )
        }
        if (workouts.isEmpty()) {
            return WorkoutImportResult.Failure(if (activities.isEmpty() && !sawTrackpoint) ImportFailure.NO_ACTIVITY else ImportFailure.NO_TIME)
        }
        return WorkoutImportResult.Success(ImportFormat.TCX, workouts.sortedBy { it.startedAt })
    }
}
