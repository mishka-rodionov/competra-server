package com.competra.data.routing

import com.competra.data.requests.orienteering.ChipAssignmentRequest
import com.competra.data.requests.orienteering.SaveCompetitionRunsRequest
import com.competra.data.response.base.BaseError
import com.competra.data.response.base.CommonModel
import com.competra.data.services.ChipAssignmentService
import com.competra.data.services.CompetitionRunService
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.auth.jwt.JWTPrincipal
import io.ktor.server.auth.principal
import io.ktor.server.request.receive
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post

/**
 * Публичные эндпоинты заходов (docs/specs/labyrinth.md): заходы с сеткой и итог по заходам.
 */
fun Route.competitionRunsPublicRoutes(runService: CompetitionRunService) {
    get("/event/orienteering/runs") {
        val competitionId = call.request.queryParameters["competitionId"]
            ?: return@get call.badRequest("competitionId is required")
        call.ok(runService.getByCompetition(competitionId))
    }

    // Итог по зачётным заходам; result = null, если у соревнования нет заходов.
    get("/event/orienteering/competitions/{id}/standings") {
        val id = call.parameters["id"] ?: return@get call.badRequest("id is required")
        call.ok(runService.getStandings(id))
    }
}

/**
 * Защищённые эндпоинты: сохранение заходов и сетки, привязки чипов (docs/specs/chip-reuse.md).
 */
fun Route.competitionRunsRoutes(runService: CompetitionRunService, chipAssignmentService: ChipAssignmentService) {
    post("/event/orienteering/save/runs") {
        val userId = call.userIdOrNull() ?: return@post call.unauthorized()
        val req = call.receive<SaveCompetitionRunsRequest>()
        call.ok(runService.save(req, userId))
    }

    get("/event/orienteering/chip-assignments") {
        val userId = call.userIdOrNull() ?: return@get call.unauthorized()
        val competitionId = call.request.queryParameters["competitionId"]
            ?: return@get call.badRequest("competitionId is required")
        call.ok(chipAssignmentService.getByCompetition(competitionId, userId))
    }

    post("/event/orienteering/save/chip-assignments") {
        val userId = call.userIdOrNull() ?: return@post call.unauthorized()
        val requests = call.receive<List<ChipAssignmentRequest>>()
        call.ok(chipAssignmentService.upsertAll(requests, userId))
    }
}

private fun ApplicationCall.userIdOrNull(): String? =
    principal<JWTPrincipal>()?.payload?.getClaim("userId")?.asString()

private suspend fun ApplicationCall.ok(result: Any?) =
    respond(CommonModel<Any>().also { model -> model.status = 1; model.result = result })

private suspend fun ApplicationCall.badRequest(message: String) = respond(
    HttpStatusCode.BadRequest,
    CommonModel<Any>().also { it.status = 0; it.errors = listOf(BaseError(400, message)) }
)

private suspend fun ApplicationCall.unauthorized() = respond(
    HttpStatusCode.Unauthorized,
    CommonModel<Any>().also { it.status = 0; it.errors = listOf(BaseError(401, "Unauthorized")) }
)
