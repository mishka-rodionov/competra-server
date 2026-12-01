package com.competra.data.requests.diary

import com.google.gson.annotations.SerializedName

/**
 * Внешний id тренировки у источника (`workout_source_links`, `watch-sync.md`, раздел 10.2). В запросе клиент шлёт
 * только `HEALTH_CONNECT` (id записи Health Connect); в ответе — все связи, в том числе тренировки-старта.
 */
data class WorkoutSourceLinkDto(
    @SerializedName("source") val source: String,
    @SerializedName("externalId") val externalId: String
)
