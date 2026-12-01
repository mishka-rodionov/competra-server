package com.competra.data.services

import com.competra.data.database.entity.diary.DeviceConnections
import com.competra.data.database.entity.diary.UserDeviceSyncConsents
import com.competra.data.database.ioTransaction
import com.competra.data.requests.diary.HealthConnectStateRequest
import com.competra.data.response.diary.DeviceConnectionResponse
import com.competra.data.response.diary.DeviceConnectionsResponse
import com.competra.domain.diary.DeviceProvider
import com.competra.domain.diary.DeviceSync
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.isNull
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update

/** Подключение нельзя сохранить: пользователь не давал согласия на получение данных с часов (раздел 8). */
class DeviceSyncConsentRequiredException : RuntimeException("CONSENT_REQUIRED")

/**
 * Подключения часов и сервисов и согласие на получение данных с них (`watch-sync.md`, разделы 8 и 10). В этапе И1 —
 * состояние Health Connect, о котором сообщает телефон, и согласие `users.device_sync_consent_at`.
 */
class DeviceConnectionService(private val clock: () -> Long = System::currentTimeMillis) {

    /** Подключения пользователя и время согласия. */
    suspend fun list(userId: String): DeviceConnectionsResponse = ioTransaction {
        DeviceConnectionsResponse(
            consentAt = consentAt(userId),
            connections = DeviceConnections.selectAll()
                .where { DeviceConnections.userId eq userId }
                .orderBy(DeviceConnections.provider)
                .map { it.toResponse() }
        )
    }

    /**
     * Телефон сообщает состояние Health Connect: подключение создаётся при первом сообщении и обновляется дальше.
     * Без согласия — [DeviceSyncConsentRequiredException].
     */
    suspend fun reportHealthConnect(userId: String, req: HealthConnectStateRequest): DeviceConnectionResponse = ioTransaction {
        if (consentAt(userId) == null) throw DeviceSyncConsentRequiredException()
        val now = clock()
        val provider = DeviceProvider.HEALTH_CONNECT.name
        val status = DeviceSync.reportedStatusOf(req.status).name
        val lastSync = DeviceSync.lastSyncAtOf(req.lastSyncAt, now)
        val error = DeviceSync.errorOf(req.lastError)?.name
        val label = DeviceSync.deviceLabelOf(req.deviceLabel)
        val skipped = (req.skippedCount ?: 0).coerceAtLeast(0)
        val existing = DeviceConnections.selectAll()
            .where { (DeviceConnections.userId eq userId) and (DeviceConnections.provider eq provider) }
            .singleOrNull()
        if (existing == null) {
            DeviceConnections.insert {
                it[DeviceConnections.userId] = userId
                it[DeviceConnections.provider] = provider
                it[DeviceConnections.status] = status
                it[lastSyncAt] = lastSync
                it[lastError] = error
                it[deviceLabel] = label
                it[skippedCount] = skipped
                it[connectedAt] = now
                it[updatedAt] = now
            }
        } else {
            DeviceConnections.update({ DeviceConnections.id eq existing[DeviceConnections.id] }) {
                it[DeviceConnections.status] = status
                // Сообщение об ошибке без времени синхронизации не стирает прошлую удачную.
                it[lastSyncAt] = lastSync ?: existing[DeviceConnections.lastSyncAt]
                it[lastError] = error
                it[deviceLabel] = label ?: existing[DeviceConnections.deviceLabel]
                it[skippedCount] = skipped
                it[updatedAt] = now
            }
        }
        DeviceConnections.selectAll()
            .where { (DeviceConnections.userId eq userId) and (DeviceConnections.provider eq provider) }
            .single()
            .toResponse()
    }

    /** Отключить канал. Полученные тренировки остаются. `false` — подключения не было. */
    suspend fun disconnect(userId: String, provider: DeviceProvider): Boolean = ioTransaction {
        @Suppress("DEPRECATION")
        DeviceConnections.deleteWhere { (DeviceConnections.userId eq userId) and (DeviceConnections.provider eq provider.name) } > 0
    }

    /** Дать согласие. Повторный вызов время первого согласия не меняет. */
    suspend fun giveConsent(userId: String): Long? = ioTransaction {
        UserDeviceSyncConsents.update({ (UserDeviceSyncConsents.id eq userId) and UserDeviceSyncConsents.deviceSyncConsentAt.isNull() }) {
            it[deviceSyncConsentAt] = clock()
        }
        consentAt(userId)
    }

    /** Отозвать согласие — отключаются все каналы (раздел 8). Полученные тренировки остаются. */
    suspend fun revokeConsent(userId: String) = ioTransaction {
        UserDeviceSyncConsents.update({ UserDeviceSyncConsents.id eq userId }) { it[deviceSyncConsentAt] = null }
        @Suppress("DEPRECATION")
        DeviceConnections.deleteWhere { DeviceConnections.userId eq userId }
    }

    private fun consentAt(userId: String): Long? =
        UserDeviceSyncConsents.selectAll().where { UserDeviceSyncConsents.id eq userId }.singleOrNull()
            ?.get(UserDeviceSyncConsents.deviceSyncConsentAt)

    private fun ResultRow.toResponse() = DeviceConnectionResponse(
        provider = this[DeviceConnections.provider],
        status = this[DeviceConnections.status],
        lastSyncAt = this[DeviceConnections.lastSyncAt],
        lastError = this[DeviceConnections.lastError],
        deviceLabel = this[DeviceConnections.deviceLabel],
        skippedCount = this[DeviceConnections.skippedCount],
        connectedAt = this[DeviceConnections.connectedAt],
        updatedAt = this[DeviceConnections.updatedAt]
    )
}
