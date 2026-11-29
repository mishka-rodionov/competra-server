package com.competra.data.response.diary

import com.competra.data.requests.diary.CoursePointDto
import com.google.gson.annotations.SerializedName

/** Тренировочная дистанция владельца. Удалённые приходят с [isDeleted] = true — для синка между устройствами. */
data class TrainingCourseResponse(
    @SerializedName("id") val id: Long,
    @SerializedName("name") val name: String,
    @SerializedName("points") val points: List<CoursePointDto>,
    @SerializedName("mapUrl") val mapUrl: String? = null,
    @SerializedName("mapTopLeftLat") val mapTopLeftLat: Double? = null,
    @SerializedName("mapTopLeftLng") val mapTopLeftLng: Double? = null,
    @SerializedName("mapTopRightLat") val mapTopRightLat: Double? = null,
    @SerializedName("mapTopRightLng") val mapTopRightLng: Double? = null,
    @SerializedName("mapBottomRightLat") val mapBottomRightLat: Double? = null,
    @SerializedName("mapBottomRightLng") val mapBottomRightLng: Double? = null,
    @SerializedName("source") val source: String,
    @SerializedName("sourceDistanceId") val sourceDistanceId: Long? = null,
    @SerializedName("clubId") val clubId: String? = null,
    @SerializedName("isDeleted") val isDeleted: Boolean = false,
    @SerializedName("updatedAt") val updatedAt: Long = 0L
)
