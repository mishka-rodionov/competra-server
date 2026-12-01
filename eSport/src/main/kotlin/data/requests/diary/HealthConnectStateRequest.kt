package com.competra.data.requests.diary

import com.google.gson.annotations.SerializedName

/**
 * Состояние Health Connect на телефоне (`PUT /api/diary/connections/health-connect`, `watch-sync.md`, раздел 10.2) —
 * чтобы веб показал «Подключено на телефоне (Pixel 8), последняя синхронизация 12:40».
 *
 * @property status ACTIVE / ERROR; иное — ACTIVE.
 * @property lastSyncAt Последняя успешная синхронизация, Unix ms.
 * @property lastError Код ошибки: NO_PERMISSION / ROUTE_CONSENT / NETWORK / PARSE_ERROR (не текст).
 * @property deviceLabel Модель телефона, до 100 символов.
 * @property skippedCount Сколько записей пропущено при последней синхронизации (без длительности).
 */
data class HealthConnectStateRequest(
    @SerializedName("status") val status: String? = null,
    @SerializedName("lastSyncAt") val lastSyncAt: Long? = null,
    @SerializedName("lastError") val lastError: String? = null,
    @SerializedName("deviceLabel") val deviceLabel: String? = null,
    @SerializedName("skippedCount") val skippedCount: Int? = null
)
