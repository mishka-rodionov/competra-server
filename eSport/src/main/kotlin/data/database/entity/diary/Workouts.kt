package com.competra.data.database.entity.diary

import org.jetbrains.exposed.v1.core.ReferenceOption
import org.jetbrains.exposed.v1.core.Table
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.greaterEq
import org.jetbrains.exposed.v1.core.lessEq

/** Тренировочный дневник — независимый домен, не связан с Competitions. */
object Workouts : Table("workouts") {
    val id = long("id").autoIncrement()
    val userId = varchar("user_id", 200)
    val sportType = varchar("sport_type", 20)
    val status = varchar("status", 20)
    val scheduledDate = long("scheduled_date").nullable()
    val startedAt = long("started_at").nullable()
    val durationSeconds = integer("duration_seconds").nullable()
    val distanceMeters = integer("distance_meters").nullable()
    val elevationGainMeters = integer("elevation_gain_meters").nullable()
    val notes = varchar("notes", 1000).nullable()
    val track = text("track").nullable()
    /** Пульс тренировки, `HeartRateCodec` (`tOffsetSec:bpm;…`). Видит только владелец. */
    val hrTrack = text("hr_track").nullable()
    val avgHeartRate = integer("avg_heart_rate").nullable()
    val maxHeartRate = integer("max_heart_rate").nullable()
    /** REGULAR — обычная тренировка, AZIMUTH — тренировка азимута по тренировочной дистанции. */
    val trainingKind = varchar("training_kind", 20).default("REGULAR")
    /** Тренировочная дистанция азимутной тренировки (того же владельца). */
    val trainingCourseId = long("training_course_id")
        .references(TrainingCourses.id, onDelete = ReferenceOption.SET_NULL)
        .nullable()
    /** BLIND / CORRIDOR / COACH. */
    val azimuthMode = varchar("azimuth_mode", 20).nullable()
    val corridorHalfWidthMeters = integer("corridor_half_width_m").nullable()
    /** Медианная точность GPS за тренировку, м — для подстройки порогов азимута. */
    val medianGpsAccuracyMeters = double("median_gps_accuracy_m").nullable()
    /** Плановая тренировка, по которой выполнена эта (того же владельца). Одна плановая — не больше одной тренировки. */
    val plannedSessionId = long("planned_session_id")
        .references(PlannedSessions.id, onDelete = ReferenceOption.SET_NULL)
        .nullable()
    /** Тип тренировки (`WorkoutType`), `null` — не указан. */
    val workoutType = varchar("workout_type", 20).nullable()
    /** Субъективная тяжесть 1–10; `null` — не поставлена (тогда нагрузка тренировки не считается). */
    val rpe = integer("rpe").nullable().check("chk_workouts_rpe") { (it greaterEq 1) and (it lessEq 10) }
    /** Мягкое удаление: надгробие отдаётся в `GET ?includeDeleted=true`, чтобы телефон убрал тренировку. */
    val isDeleted = bool("is_deleted").default(false)
    /**
     * APP / MANUAL / FILE / COMPETITION / HEALTH_CONNECT / POLAR (`WorkoutSource`); `null` — тренировка до этапа 3в.
     */
    val workoutSource = varchar("source", 20).nullable()
    /**
     * Внешний id основного источника — копия для совместимости API (`externalId`): у тренировки-старта — id участника
     * соревнования. Поиск по внешним id и их уникальность — в [WorkoutSourceLinks] (`watch-sync.md`, раздел 10.1).
     */
    val externalId = varchar("external_id", 100).nullable()
    /** Кто записал тренировку у источника: «Garmin Connect», «Polar Flow», «Samsung Health»; для облаков — модель часов. */
    val sourceApp = varchar("source_app", 100).nullable()
    /** Соревнование тренировки-старта. */
    val sourceCompetitionId = varchar("source_competition_id", 36).nullable()
    /** Строка результата, которую сервер записал в заметку последней, — её заменяет следующая синхронизация. */
    val externalNote = varchar("external_note", 300).nullable()
    /** Тренировку-старт создал сервер (а не дописал в тренировку телефона): только у таких он правит время и дистанцию. */
    val isAutoCreated = bool("is_auto_created").default(false)
    /**
     * Время по зонам, введённое вручную (этап 4е): JSON из пяти целых секунд Z1..Z5 `[0,1800,600,0,0]`; `null` — не
     * введены. Учитывается клиентом только у тренировки без пульса ([hrTrack]).
     */
    val manualZoneSeconds = text("manual_zone_seconds").nullable()
    val updatedAt = long("updated_at").default(0L)

    override val primaryKey = PrimaryKey(id)
}

/**
 * Все внешние id тренировки (`watch-sync.md`, разделы 6 и 10.1): тренировка-старт (`COMPETITION` — id участника),
 * записи Health Connect (`HEALTH_CONNECT` — `metadata.id`), позже облака производителей. У объединённой тренировки —
 * несколько связей. Ключ `(user_id, source, external_id)` — не больше одной тренировки на внешний id; связь удалённой
 * тренировки остаётся (надгробие), поэтому та же запись не импортируется снова.
 */
object WorkoutSourceLinks : Table("workout_source_links") {
    val workoutId = long("workout_id").references(Workouts.id, onDelete = ReferenceOption.CASCADE)
    val userId = varchar("user_id", 200)
    val linkSource = varchar("source", 20)
    val externalId = varchar("external_id", 100)
    val createdAt = long("created_at").default(0L)

    override val primaryKey = PrimaryKey(userId, linkSource, externalId)

    init {
        index("idx_workout_source_links_workout", false, workoutId)
    }
}

object RunDetails : Table("run_details") {
    val workoutId = long("workout_id").references(Workouts.id, onDelete = ReferenceOption.CASCADE)
    val cadenceSpm = integer("cadence_spm").nullable()

    override val primaryKey = PrimaryKey(workoutId)
}

object BikeDetails : Table("bike_details") {
    val workoutId = long("workout_id").references(Workouts.id, onDelete = ReferenceOption.CASCADE)
    val cadenceRpm = integer("cadence_rpm").nullable()
    val powerWatts = integer("power_watts").nullable()

    override val primaryKey = PrimaryKey(workoutId)
}

object SkiDetails : Table("ski_details") {
    val workoutId = long("workout_id").references(Workouts.id, onDelete = ReferenceOption.CASCADE)
    val style = varchar("style", 20)

    override val primaryKey = PrimaryKey(workoutId)
}
