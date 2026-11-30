package com.competra.data.routing

import com.auth0.jwt.JWT
import com.auth0.jwt.algorithms.Algorithm
import com.competra.configureSerialization
import com.google.gson.JsonParser
import io.ktor.client.request.forms.formData
import io.ktor.client.request.forms.submitFormWithBinaryData
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.install
import io.ktor.server.auth.Authentication
import io.ktor.server.auth.authenticate
import io.ktor.server.auth.jwt.JWTPrincipal
import io.ktor.server.auth.jwt.jwt
import io.ktor.server.routing.routing
import io.ktor.server.testing.ApplicationTestBuilder
import io.ktor.server.testing.testApplication
import kotlin.test.Test
import kotlin.test.assertEquals

/** `POST /api/diary/import` (этап 4а): черновики без сохранения, ошибки разбора — 422 с кодом, без входа — 401. */
class DiaryImportRouteTest {

    private val secret = "test-secret"
    private val token = JWT.create().withClaim("userId", "user-1").sign(Algorithm.HMAC256(secret))

    private fun ApplicationTestBuilder.setUp() {
        application {
            configureSerialization()
            install(Authentication) {
                jwt("auth-jwt") {
                    verifier(JWT.require(Algorithm.HMAC256(secret)).build())
                    validate { JWTPrincipal(it.payload) }
                }
            }
            routing { authenticate("auth-jwt") { importRoutes() } }
        }
    }

    private fun file(name: String): ByteArray = javaClass.classLoader!!.getResource("import/$name")!!.readBytes()

    private suspend fun ApplicationTestBuilder.upload(name: String, bytes: ByteArray, auth: Boolean = true) =
        client.submitFormWithBinaryData(
            url = "/diary/import",
            formData = formData {
                append("file", bytes, Headers.build { append(HttpHeaders.ContentDisposition, "filename=\"$name\"") })
            }
        ) { if (auth) header(HttpHeaders.Authorization, "Bearer $token") }

    @Test
    fun `fit file returns drafts`() = testApplication {
        setUp()
        val response = upload("coros-triathlon.fit", file("coros-triathlon.fit"))
        assertEquals(HttpStatusCode.OK, response.status)
        val body = JsonParser.parseString(response.bodyAsText()).asJsonObject
        assertEquals(1, body["status"].asInt)
        val result = body.getAsJsonObject("result")
        assertEquals("FIT", result["format"].asString)
        val workouts = result.getAsJsonArray("workouts").map { it.asJsonObject }
        assertEquals(listOf("swimming", "cycling", "running"), workouts.map { it["sportName"].asString })
        assertEquals("coros", workouts.first()["sourceApp"].asString)
        // Gson не пишет null: вид спорта плавания не сопоставлен — поля нет.
        assertEquals(null, workouts.first()["sportType"])
        assertEquals("CYCLING", workouts[1]["sportType"].asString)
    }

    @Test
    fun `parse failures are 422 with a reason code`() = testApplication {
        setUp()
        val route = upload("garmin-route.gpx", file("garmin-route.gpx"))
        assertEquals(HttpStatusCode.UnprocessableEntity, route.status)
        assertEquals("NO_TIME", JsonParser.parseString(route.bodyAsText()).asJsonObject.getAsJsonArray("errors")[0].asJsonObject["message"].asString)

        val text = upload("notes.txt", "hello".toByteArray())
        assertEquals(HttpStatusCode.UnprocessableEntity, text.status)
        assertEquals("UNSUPPORTED_FORMAT", JsonParser.parseString(text.bodyAsText()).asJsonObject.getAsJsonArray("errors")[0].asJsonObject["message"].asString)
    }

    @Test
    fun `without login is 401`() = testApplication {
        setUp()
        assertEquals(HttpStatusCode.Unauthorized, upload("a.fit", file("garmin-strength.fit"), auth = false).status)
    }
}
