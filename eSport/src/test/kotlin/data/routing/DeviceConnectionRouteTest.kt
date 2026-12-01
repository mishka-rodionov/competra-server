package com.competra.data.routing

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.competra.configureSerialization
import com.competra.data.database.entity.diary.DeviceConnections
import com.competra.data.database.entity.diary.UserDeviceSyncConsents
import com.competra.data.services.DeviceConnectionService
import com.google.gson.JsonParser
import io.ktor.client.request.delete
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.put
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.jwt.JWTPrincipal
import io.ktor.server.auth.jwt.jwt
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import org.jetbrains.exposed.v1.jdbc.Database
import org.jetbrains.exposed.v1.jdbc.SchemaUtils
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.util.UUID
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** «Часы и сервисы» (`watch-sync.md`, раздел 10.2): 401 без входа, 403 без согласия, путь подключения и отключения. */
class DeviceConnectionRouteTest {

    private val secret = "test-secret"
    private val token = JWT.create().withClaim("userId", "user-1").sign(Algorithm.HMAC256(secret))

    @BeforeTest
    fun setUpDatabase() {
        Database.connect(
            url = "jdbc:h2:mem:device-routes-${UUID.randomUUID()};MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DB_CLOSE_DELAY=-1",
            driver = "org.h2.Driver"
        )
        transaction {
            SchemaUtils.create(UserDeviceSyncConsents, DeviceConnections)
            UserDeviceSyncConsents.insert { it[id] = "user-1" }
        }
    }

    private fun ApplicationTestBuilder.setUp() {
        application {
            configureSerialization()
            install(Authentication) {
                jwt("auth-jwt") {
                    verifier(JWT.require(Algorithm.HMAC256(secret)).build())
                    validate { JWTPrincipal(it.payload) }
                }
            }
            routing { authenticate("auth-jwt") { deviceConnectionRoutes(DeviceConnectionService()) } }
        }
    }

    private val state = """{"status":"ACTIVE","lastSyncAt":1000,"deviceLabel":"Pixel 8","skippedCount":1}"""

    @Test
    fun `without login is 401`() = testApplication {
        setUp()
        assertEquals(HttpStatusCode.Unauthorized, client.get("/diary/connections").status)
    }

    @Test
    fun `consent, report, list, disconnect`() = testApplication {
        setUp()
        val auth: io.ktor.client.request.HttpRequestBuilder.() -> Unit = { header(HttpHeaders.Authorization, "Bearer $token") }
        val forbidden = client.put("/diary/connections/health-connect") {
            auth(); contentType(ContentType.Application.Json); setBody(state)
        }
        assertEquals(HttpStatusCode.Forbidden, forbidden.status)
        assertEquals(
            "CONSENT_REQUIRED",
            JsonParser.parseString(forbidden.bodyAsText()).asJsonObject.getAsJsonArray("errors")[0].asJsonObject["message"].asString
        )

        assertEquals(HttpStatusCode.OK, client.post("/user/device-sync-consent") { auth() }.status)
        val saved = client.put("/diary/connections/health-connect") { auth(); contentType(ContentType.Application.Json); setBody(state) }
        assertEquals(HttpStatusCode.OK, saved.status)

        val listed = JsonParser.parseString(client.get("/diary/connections") { auth() }.bodyAsText()).asJsonObject.getAsJsonObject("result")
        val connection = listed.getAsJsonArray("connections").single().asJsonObject
        assertEquals("HEALTH_CONNECT", connection["provider"].asString)
        assertEquals("Pixel 8", connection["deviceLabel"].asString)
        assertEquals(false, connection.has("accessTokenEnc"))
        assertEquals(true, listed.has("consentAt"))

        assertEquals(HttpStatusCode.NotFound, client.delete("/diary/connections/garmin") { auth() }.status)
        assertEquals(HttpStatusCode.OK, client.delete("/diary/connections/health-connect") { auth() }.status)
        val empty = JsonParser.parseString(client.get("/diary/connections") { auth() }.bodyAsText()).asJsonObject.getAsJsonObject("result")
        assertEquals(0, empty.getAsJsonArray("connections").size())

        assertEquals(HttpStatusCode.OK, client.delete("/user/device-sync-consent") { auth() }.status)
        val revoked = JsonParser.parseString(client.get("/diary/connections") { auth() }.bodyAsText()).asJsonObject.getAsJsonObject("result")
        assertEquals(false, revoked.has("consentAt"))
    }
}
