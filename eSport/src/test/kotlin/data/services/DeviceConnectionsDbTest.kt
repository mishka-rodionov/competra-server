package com.competra.data.services

import com.competra.data.database.entity.diary.DeviceConnections
import com.competra.data.database.entity.diary.UserDeviceSyncConsents
import com.competra.data.requests.diary.HealthConnectStateRequest
import com.competra.domain.diary.DeviceProvider
import kotlinx.coroutines.runBlocking
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.util.UUID
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** «Часы и сервисы» (`watch-sync.md`, И1) на H2: согласие, состояние Health Connect с телефона, отключение, отзыв. */
class DeviceConnectionsDbTest {

    private lateinit var database: Database
    private var now = 1_000_000L
    private val service = DeviceConnectionService(clock = { now })
    private val user = "user-1"

    @BeforeTest
    fun setUp() {
        database = Database.connect(
            url = "jdbc:h2:mem:devices-${UUID.randomUUID()};MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
            driver = "org.h2.Driver"
        )
        transaction(database) {
            SchemaUtils.create(UserDeviceSyncConsents, DeviceConnections)
            listOf(user, "user-2").forEach { id -> UserDeviceSyncConsents.insert { it[UserDeviceSyncConsents.id] = id } }
        }
    }

    private fun state(status: String? = "ACTIVE", lastSyncAt: Long? = 900_000L, error: String? = null, label: String? = " Pixel 8 ", skipped: Int? = 2) =
        HealthConnectStateRequest(status = status, lastSyncAt = lastSyncAt, lastError = error, deviceLabel = label, skippedCount = skipped)

    @Test
    fun `health connect state needs consent`() = runBlocking<Unit> {
        assertFailsWith<DeviceSyncConsentRequiredException> { service.reportHealthConnect(user, state()) }
        assertNull(service.list(user).consentAt)
        assertTrue(service.list(user).connections.isEmpty())
    }

    @Test
    fun `phone reports state, web lists it without changing first consent`() = runBlocking<Unit> {
        assertEquals(now, service.giveConsent(user))
        now += 10
        assertEquals(1_000_000L, service.giveConsent(user), "повторное согласие время не меняет")

        val first = service.reportHealthConnect(user, state())
        assertEquals("HEALTH_CONNECT", first.provider)
        assertEquals("ACTIVE", first.status)
        assertEquals("Pixel 8", first.deviceLabel)
        assertEquals(2, first.skippedCount)
        assertEquals(now, first.connectedAt)

        // Ошибка без времени синхронизации прошлую удачную не стирает; текст ошибки и будущее время не сохраняются.
        now += 1000
        val failed = service.reportHealthConnect(user, state(status = "ERROR", lastSyncAt = null, error = "NO_PERMISSION", label = null, skipped = -1))
        assertEquals("ERROR", failed.status)
        assertEquals(900_000L, failed.lastSyncAt)
        assertEquals("NO_PERMISSION", failed.lastError)
        assertEquals("Pixel 8", failed.deviceLabel)
        assertEquals(0, failed.skippedCount)
        assertEquals(1_000_010L, failed.connectedAt)

        val text = service.reportHealthConnect(user, state(status = "REVOKED", lastSyncAt = now + 99_999, error = "java.io.IOException: boom"))
        assertEquals("ACTIVE", text.status)
        assertNull(text.lastError)
        assertEquals(now, text.lastSyncAt)

        val listed = service.list(user)
        assertEquals(1_000_000L, listed.consentAt)
        assertEquals(listOf("HEALTH_CONNECT"), listed.connections.map { it.provider })
        assertTrue(service.list("user-2").connections.isEmpty())
    }

    @Test
    fun `disconnect and consent revocation remove connections`() = runBlocking<Unit> {
        service.giveConsent(user)
        service.reportHealthConnect(user, state())
        assertTrue(service.disconnect(user, DeviceProvider.HEALTH_CONNECT))
        assertTrue(!service.disconnect(user, DeviceProvider.HEALTH_CONNECT))

        service.reportHealthConnect(user, state())
        service.revokeConsent(user)
        assertNull(service.list(user).consentAt)
        assertTrue(service.list(user).connections.isEmpty())
        assertFailsWith<DeviceSyncConsentRequiredException> { service.reportHealthConnect(user, state()) }
    }
}
