package com.competra.data.requests.diary

import com.google.gson.annotations.SerializedName

/** Шаблон недели (этап 3д): upsert без 409, сервер ориентируется на [planTemplateId]. */
data class PlanTemplateRequest(
    @SerializedName("planTemplateId") val planTemplateId: Long?,
    /** До 200 символов, обязательно. */
    @SerializedName("title") val title: String?,
    /** Плановые шаблона, не больше 50; неверные (день недели вне 1–7, нет вида спорта) отбрасываются. */
    @SerializedName("sessions") val sessions: List<TemplateSessionDto>?
)

/** Плановая шаблона — как плановая, но вместо дня — день недели. Тот же формат в ответе и в колонке `sessions`. */
data class TemplateSessionDto(
    /** 1 — понедельник … 7 — воскресенье. */
    @SerializedName("dayOfWeek") val dayOfWeek: Int,
    @SerializedName("sortOrder") val sortOrder: Int? = null,
    @SerializedName("sportType") val sportType: String?,
    @SerializedName("workoutType") val workoutType: String?,
    @SerializedName("title") val title: String? = null,
    @SerializedName("description") val description: String? = null,
    @SerializedName("targetDurationSeconds") val targetDurationSeconds: Int? = null,
    @SerializedName("targetDistanceMeters") val targetDistanceMeters: Int? = null,
    @SerializedName("targetIntensityType") val targetIntensityType: String? = null,
    @SerializedName("targetIntensityValue") val targetIntensityValue: Int? = null
)
