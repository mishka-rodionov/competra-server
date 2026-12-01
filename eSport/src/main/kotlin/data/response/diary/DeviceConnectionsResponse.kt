package com.competra.data.response.diary

import com.google.gson.annotations.SerializedName

/**
 * Подключения часов и сервисов пользователя (`GET /api/diary/connections`). Без токенов.
 *
 * @property consentAt Согласие на получение данных с часов, Unix ms; `null` — не давалось или отозвано.
 */
data class DeviceConnectionsResponse(
    @SerializedName("consentAt") val consentAt: Long?,
    @SerializedName("connections") val connections: List<DeviceConnectionResponse>
)

/**
 * Одно подключение.
 *
 * @property provider HEALTH_CONNECT / POLAR.
 * @property status ACTIVE / REVOKED / ERROR.
 * @property lastError Код ошибки (`DeviceSyncError`).
 * @property deviceLabel Для Health Connect — модель телефона.
 * @property skippedCount Пропущено записей при последней синхронизации.
 */
data class DeviceConnectionResponse(
    @SerializedName("provider") val provider: String,
    @SerializedName("status") val status: String,
    @SerializedName("lastSyncAt") val lastSyncAt: Long?,
    @SerializedName("lastError") val lastError: String?,
    @SerializedName("deviceLabel") val deviceLabel: String?,
    @SerializedName("skippedCount") val skippedCount: Int,
    @SerializedName("connectedAt") val connectedAt: Long,
    @SerializedName("updatedAt") val updatedAt: Long
)

/** Ответ `POST /api/user/device-sync-consent`: время согласия, Unix ms. */
data class DeviceSyncConsentResponse(
    @SerializedName("consentAt") val consentAt: Long?
)
