package com.competra.data.response.diary

import com.competra.data.requests.diary.TemplateSessionDto
import com.google.gson.annotations.SerializedName

/** Шаблон недели; удалённые ([isDeleted]) тоже отдаются — для синка. */
data class PlanTemplateResponse(
    @SerializedName("id") val id: Long,
    @SerializedName("title") val title: String,
    @SerializedName("sessions") val sessions: List<TemplateSessionDto>,
    @SerializedName("isDeleted") val isDeleted: Boolean,
    @SerializedName("updatedAt") val updatedAt: Long
)
