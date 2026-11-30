package com.competra.data.database.entity.diary

import org.jetbrains.exposed.v1.core.ReferenceOption
import org.jetbrains.exposed.v1.core.Table

/**
 * Круги тренировки (спека `training-plan-stages-3-4.md`, раздел 9.1): в этапе 4а — из импортированного файла FIT / TCX,
 * в 4б — шаги структуры и кнопка «Круг». Приходят вместе с тренировкой (`WorkoutRequest.laps`) и заменяются целиком.
 */
object WorkoutLaps : Table("workout_laps") {
    val workoutId = long("workout_id").references(Workouts.id, onDelete = ReferenceOption.CASCADE)
    val lapIndex = integer("lap_index")
    /** Шаг структуры плановой (этап 4б); `null` — круг не по шагу. */
    val stepIndex = integer("step_index").nullable()
    /** Начало и конец — секунды от начала тренировки (у тренировки-старта начало может быть меньше нуля). */
    val startOffsetSeconds = integer("start_offset_s")
    val endOffsetSeconds = integer("end_offset_s")
    val distanceMeters = integer("distance_m").nullable()
    val avgHeartRate = integer("avg_hr").nullable()
    val avgPaceSecPerKm = integer("avg_pace_s_per_km").nullable()
    /** Доля времени в цели шага, 0–100 (этап 4б). */
    val targetShare = integer("target_share").nullable()
    val isManual = bool("is_manual").default(false)

    override val primaryKey = PrimaryKey(workoutId, lapIndex)
}
