package com.competra.data.requests.diary

import com.google.gson.annotations.SerializedName

/**
 * Создание/обновление тренировочной дистанции. Как и у тренировок, без конфликт-резолвинга:
 * дистанция однопользовательская, сервер перезаписывает запись владельца по [trainingCourseId].
 */
data class TrainingCourseRequest(
    @SerializedName("trainingCourseId") val trainingCourseId: Long?,
    @SerializedName("name") val name: String,
    @SerializedName("points") val points: List<CoursePointDto>,
    @SerializedName("mapUrl") val mapUrl: String? = null,
    @SerializedName("mapTopLeftLat") val mapTopLeftLat: Double? = null,
    @SerializedName("mapTopLeftLng") val mapTopLeftLng: Double? = null,
    @SerializedName("mapTopRightLat") val mapTopRightLat: Double? = null,
    @SerializedName("mapTopRightLng") val mapTopRightLng: Double? = null,
    @SerializedName("mapBottomRightLat") val mapBottomRightLat: Double? = null,
    @SerializedName("mapBottomRightLng") val mapBottomRightLng: Double? = null,
    /** COMPETITION_DISTANCE / MANUAL / WEB_IMPORT / IOF_IMPORT. */
    @SerializedName("source") val source: String,
    @SerializedName("sourceDistanceId") val sourceDistanceId: Long? = null
)

/** Точка тренировочной дистанции (общая для запроса и ответа). */
data class CoursePointDto(
    @SerializedName("label") val label: String,
    @SerializedName("latitude") val latitude: Double,
    @SerializedName("longitude") val longitude: Double
)

/** Итог перегона азимутной тренировки (общий для запроса и ответа). Отклонения: `+` — справа, `−` — слева. */
data class AzimuthLegResultDto(
    @SerializedName("legIndex") val legIndex: Int,
    @SerializedName("fromLabel") val fromLabel: String,
    @SerializedName("toLabel") val toLabel: String,
    @SerializedName("lengthMeters") val lengthMeters: Int,
    @SerializedName("durationSeconds") val durationSeconds: Int? = null,
    @SerializedName("maxDeviationMeters") val maxDeviationMeters: Int? = null,
    @SerializedName("meanDeviationMeters") val meanDeviationMeters: Int? = null,
    @SerializedName("rmsDeviationMeters") val rmsDeviationMeters: Int? = null,
    @SerializedName("finishMissMeters") val finishMissMeters: Int? = null,
    @SerializedName("angularErrorDeg") val angularErrorDeg: Double? = null,
    @SerializedName("outOfCorridorSeconds") val outOfCorridorSeconds: Int? = null,
    @SerializedName("searchSeconds") val searchSeconds: Int? = null,
    @SerializedName("isSkipped") val isSkipped: Boolean = false,
    @SerializedName("hasPoorGps") val hasPoorGps: Boolean = false,
    @SerializedName("startOffsetSeconds") val startOffsetSeconds: Int? = null,
    @SerializedName("endOffsetSeconds") val endOffsetSeconds: Int? = null
)
