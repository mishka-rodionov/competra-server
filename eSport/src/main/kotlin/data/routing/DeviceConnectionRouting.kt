package com.competra.data.routing

import com.competra.data.requests.diary.HealthConnectStateRequest
import com.competra.data.response.base.BaseError
import com.competra.data.response.base.CommonModel
import com.competra.data.response.diary.DeviceSyncConsentResponse
import com.competra.data.services.DeviceConnectionService
import com.competra.data.services.DeviceSyncConsentRequiredException
import com.competra.domain.diary.DeviceProvider
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.jwt.JWTPrincipal
import io.ktor.server.auth.principal
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put

/**
 * «Часы и сервисы» (`watch-sync.md`, раздел 10.2), внутри аутентифицированного блока:
 * - `GET /diary/connections` — подключения и время согласия, без токенов;
 * - `PUT /diary/connections/health-connect` — телефон сообщает состояние Health Connect (без согласия — 403
 *   `CONSENT_REQUIRED`);
 * - `DELETE /diary/connections/{provider}` — отключить (`health-connect` / `polar`), тренировки остаются;
 * - `POST` / `DELETE /user/device-sync-consent` — дать / отозвать согласие (отзыв отключает все каналы).
 */
fun Route.deviceConnectionRoutes(service: DeviceConnectionService) {
    get("/diary/connections") {
        val userId = call.userIdOrRespond() ?: return@get
        call.respond(CommonModel<Any>().also { it.status = 1; it.result = service.list(userId) })
    }

    put("/diary/connections/health-connect") {
        val userId = call.userIdOrRespond() ?: return@put
        val request = runCatching { call.receive<HealthConnectStateRequest>() }.getOrElse {
            return@put call.respond(HttpStatusCode.BadRequest, error(400, "Invalid body"))
        }
        val saved = try {
            service.reportHealthConnect(userId, request)
        } catch (_: DeviceSyncConsentRequiredException) {
            return@put call.respond(HttpStatusCode.Forbidden, error(403, "CONSENT_REQUIRED"))
        }
        call.respond(CommonModel<Any>().also { it.status = 1; it.result = saved })
    }

    delete("/diary/connections/{provider}") {
        val userId = call.userIdOrRespond() ?: return@delete
        val provider = DeviceProvider.of(call.parameters["provider"])
            ?: return@delete call.respond(HttpStatusCode.NotFound, error(404, "Unknown provider"))
        service.disconnect(userId, provider)
        call.respond(CommonModel<Any>().also { it.status = 1 })
    }

    post("/user/device-sync-consent") {
        val userId = call.userIdOrRespond() ?: return@post
        val consentAt = service.giveConsent(userId)
        call.respond(CommonModel<Any>().also { it.status = 1; it.result = DeviceSyncConsentResponse(consentAt) })
    }

    delete("/user/device-sync-consent") {
        val userId = call.userIdOrRespond() ?: return@delete
        service.revokeConsent(userId)
        call.respond(CommonModel<Any>().also { it.status = 1; it.result = DeviceSyncConsentResponse(null) })
    }
}

private fun error(code: Int, message: String) = CommonModel<Any>().also { it.status = 0; it.errors = listOf(BaseError(code, message)) }

/** Id пользователя из токена; без него отвечает 401 и возвращает `null`. */
private suspend fun ApplicationCall.userIdOrRespond(): String? {
    val userId = principal<JWTPrincipal>()?.payload?.getClaim("userId")?.asString()
    if (userId == null) respond(HttpStatusCode.Unauthorized, error(401, "Unauthorized"))
    return userId
}
