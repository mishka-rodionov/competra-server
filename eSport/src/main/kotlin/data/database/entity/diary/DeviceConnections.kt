package com.competra.data.database.entity.diary

import org.jetbrains.exposed.v1.core.Table

/**
 * Подключения часов и сервисов к дневнику (`watch-sync.md`, раздел 10.1). В этапе И1 — только состояние Health Connect,
 * о котором сообщает телефон (для показа в вебе). Поля токенов — для облаков производителей (И2): там они хранятся
 * зашифрованными и никогда не уходят клиентам. Не больше одного подключения пользователя к провайдеру.
 */
object DeviceConnections : Table("device_connections") {
    val id = long("id").autoIncrement()
    val userId = varchar("user_id", 200)
    /** `DeviceProvider`: HEALTH_CONNECT / POLAR / … */
    val provider = varchar("provider", 20)
    /** Id пользователя у провайдера (AccessLink user id, И2). */
    val externalUserId = varchar("external_user_id", 100).nullable()
    /** Токены облака, AES-GCM (И2). */
    val accessTokenEnc = text("access_token_enc").nullable()
    val refreshTokenEnc = text("refresh_token_enc").nullable()
    val tokenExpiresAt = long("token_expires_at").nullable()
    /** `DeviceConnectionStatus`: ACTIVE / REVOKED / ERROR. */
    val status = varchar("status", 20)
    val lastSyncAt = long("last_sync_at").nullable()
    /** Код последней ошибки: NO_PERMISSION / ROUTE_CONSENT / TOKEN_REVOKED / NETWORK / PARSE_ERROR. Не текст. */
    val lastError = varchar("last_error", 50).nullable()
    /** Для Health Connect — модель телефона («Pixel 8»). */
    val deviceLabel = varchar("device_label", 100).nullable()
    /** Health Connect: сколько записей пропущено при последней синхронизации (без длительности). */
    val skippedCount = integer("skipped_count").default(0)
    val connectedAt = long("connected_at")
    val updatedAt = long("updated_at")

    override val primaryKey = PrimaryKey(id)

    init {
        uniqueIndex("uq_device_connections_user_provider", userId, provider)
    }
}

/**
 * Согласие на получение данных с часов (`users.device_sync_consent_at`, Unix ms; `watch-sync.md`, раздел 8). Отдельный
 * объект над таблицей `users`, а не колонка в `UserService.Users`: так запросы профиля не зависят от этой колонки, и
 * старт сервера на базе без неё не ломается до `ALTER` (урок 30.11.2026). Таблицу создаёт `UserService`.
 */
object UserDeviceSyncConsents : Table("users") {
    val id = varchar("id", 200)
    val deviceSyncConsentAt = long("device_sync_consent_at").nullable()
}
