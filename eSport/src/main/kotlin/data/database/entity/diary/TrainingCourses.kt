package com.competra.data.database.entity.diary

import org.jetbrains.exposed.v1.core.ReferenceOption
import org.jetbrains.exposed.v1.core.Table

/**
 * Тренировочная дистанция спортсмена для тренировки азимута в дневнике: последовательность точек
 * (старт, КП…, финиш) и необязательная геопривязанная карта-подложка — те же поля, что у `distances`.
 *
 * В этапе 1 дистанцию читает и пишет только владелец ([userId]). [clubId] — задел под дистанции
 * тренера для клуба (этап 2), пока всегда `null`. Удаление мягкое ([isDeleted]): по дистанции
 * остаются разборы прошлых тренировок.
 */
object TrainingCourses : Table("training_courses") {
    val id = long("id").autoIncrement()
    val userId = varchar("user_id", 200)
    val name = varchar("name", 200)
    /** Точки по порядку, JSON `[{"label":"С","latitude":…,"longitude":…}, …]`. */
    val points = text("points")
    val mapUrl = varchar("map_url", 500).nullable()
    val mapTopLeftLat = double("map_top_left_lat").nullable()
    val mapTopLeftLng = double("map_top_left_lng").nullable()
    val mapTopRightLat = double("map_top_right_lat").nullable()
    val mapTopRightLng = double("map_top_right_lng").nullable()
    val mapBottomRightLat = double("map_bottom_right_lat").nullable()
    val mapBottomRightLng = double("map_bottom_right_lng").nullable()
    /** COMPETITION_DISTANCE / MANUAL / WEB_IMPORT / IOF_IMPORT. */
    val courseSource = varchar("source", 30)
    /** Дистанция соревнования, с которой скопированы точки (без FK: дистанцию могут удалить). */
    val sourceDistanceId = long("source_distance_id").nullable()
    /** Клуб, которому тренер открыл дистанцию, — этап 2; в этапе 1 всегда `null`. */
    val clubId = varchar("club_id", 36).nullable()
    val isDeleted = bool("is_deleted").default(false)
    val updatedAt = long("updated_at").default(0L)

    override val primaryKey = PrimaryKey(id)
}

/**
 * Итоги перегонов азимутной тренировки — посчитаны телефоном во время бега и приходят вместе с
 * тренировкой (`WorkoutRequest.azimuthLegs`). Отклонения со знаком: `+` — справа от линии, `−` — слева.
 */
object AzimuthLegResults : Table("azimuth_leg_results") {
    val workoutId = long("workout_id").references(Workouts.id, onDelete = ReferenceOption.CASCADE)
    val legIndex = integer("leg_index")
    val fromLabel = varchar("from_label", 50)
    val toLabel = varchar("to_label", 50)
    val lengthMeters = integer("length_m")
    val durationSeconds = integer("duration_s").nullable()
    val maxDeviationMeters = integer("max_deviation_m").nullable()
    val meanDeviationMeters = integer("mean_deviation_m").nullable()
    val rmsDeviationMeters = integer("rms_deviation_m").nullable()
    val finishMissMeters = integer("finish_miss_m").nullable()
    val angularErrorDeg = double("angular_error_deg").nullable()
    val outOfCorridorSeconds = integer("out_of_corridor_s").nullable()
    val searchSeconds = integer("search_s").nullable()
    val isSkipped = bool("is_skipped").default(false)
    val hasPoorGps = bool("has_poor_gps").default(false)
    /** Начало и конец перегона — секунды от начала тренировки; по ним разбор режет трек на перегоны. */
    val startOffsetSeconds = integer("start_offset_s").nullable()
    val endOffsetSeconds = integer("end_offset_s").nullable()

    override val primaryKey = PrimaryKey(workoutId, legIndex)
}
