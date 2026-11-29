package com.competra.data.routing

import com.competra.data.requests.diary.TrainingCourseRequest
import com.competra.data.requests.diary.WorkoutRequest
import com.competra.data.response.base.BaseError
import com.competra.data.response.base.CommonModel
import com.competra.data.services.DiaryWorkoutService
import com.competra.data.services.TrainingCourseService
import io.ktor.http.*
import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.auth.jwt.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*

/**
 * Роуты тренировочного дневника. Вызывается из уже аутентифицированного блока
 * (см. `Routing.kt` — рядом с `orienteeringRoutes`/`deviceRoutes`). В отличие от
 * orienteering — без server-wins/409: тренировки всегда однопользовательские,
 * upsert просто перезаписывает запись владельца.
 */
fun Route.diaryRoutes(diaryWorkoutService: DiaryWorkoutService, trainingCourseService: TrainingCourseService) {
    post("/diary/workouts") {
        val userId = call.principal<JWTPrincipal>()?.payload?.getClaim("userId")?.asString()
            ?: return@post call.respond(
                HttpStatusCode.Unauthorized,
                CommonModel<Any>().also { it.status = 0; it.errors = listOf(BaseError(401, "Unauthorized")) }
            )
        val requests = call.receive<List<WorkoutRequest>>()
        val result = diaryWorkoutService.upsertAll(userId, requests)
        call.respond(CommonModel<Any>().also { model ->
            model.status = 1
            model.result = result
        })
    }

    get("/diary/workouts") {
        val userId = call.principal<JWTPrincipal>()?.payload?.getClaim("userId")?.asString()
            ?: return@get call.respond(
                HttpStatusCode.Unauthorized,
                CommonModel<Any>().also { it.status = 0; it.errors = listOf(BaseError(401, "Unauthorized")) }
            )
        val result = diaryWorkoutService.getByUser(userId)
        call.respond(CommonModel<Any>().also { model ->
            model.status = 1
            model.result = result
        })
    }

    delete("/diary/workouts/{id}") {
        val userId = call.principal<JWTPrincipal>()?.payload?.getClaim("userId")?.asString()
            ?: return@delete call.respond(
                HttpStatusCode.Unauthorized,
                CommonModel<Any>().also { it.status = 0; it.errors = listOf(BaseError(401, "Unauthorized")) }
            )
        val id = call.parameters["id"]?.toLongOrNull()
            ?: return@delete call.respond(
                HttpStatusCode.BadRequest,
                CommonModel<Any>().also { it.status = 0; it.errors = listOf(BaseError(400, "id is required")) }
            )
        diaryWorkoutService.deleteById(id, userId)
        call.respond(CommonModel<Any>().also { it.status = 1 })
    }

    trainingCourseRoutes(trainingCourseService)
}

private fun unauthorized() = CommonModel<Any>().also { it.status = 0; it.errors = listOf(BaseError(401, "Unauthorized")) }

private fun badRequest(message: String) = CommonModel<Any>().also { it.status = 0; it.errors = listOf(BaseError(400, message)) }

/**
 * Тренировочные дистанции азимутной тренировки. В этапе 1 — только свои: каждый запрос
 * ограничен userId из токена, чужая дистанция неотличима от несуществующей (404).
 */
private fun Route.trainingCourseRoutes(service: TrainingCourseService) {
    post("/diary/training-courses") {
        val userId = call.principal<JWTPrincipal>()?.payload?.getClaim("userId")?.asString()
            ?: return@post call.respond(HttpStatusCode.Unauthorized, unauthorized())
        val requests = call.receive<List<TrainingCourseRequest>>()
        val result = service.upsertAll(userId, requests)
        call.respond(CommonModel<Any>().also { model ->
            model.status = 1
            model.result = result
        })
    }

    get("/diary/training-courses") {
        val userId = call.principal<JWTPrincipal>()?.payload?.getClaim("userId")?.asString()
            ?: return@get call.respond(HttpStatusCode.Unauthorized, unauthorized())
        val result = service.getByUser(userId)
        call.respond(CommonModel<Any>().also { model ->
            model.status = 1
            model.result = result
        })
    }

    get("/diary/training-courses/{id}") {
        val userId = call.principal<JWTPrincipal>()?.payload?.getClaim("userId")?.asString()
            ?: return@get call.respond(HttpStatusCode.Unauthorized, unauthorized())
        val id = call.parameters["id"]?.toLongOrNull()
            ?: return@get call.respond(HttpStatusCode.BadRequest, badRequest("id is required"))
        val course = service.getById(id, userId)
            ?: return@get call.respond(
                HttpStatusCode.NotFound,
                CommonModel<Any>().also { it.status = 0; it.errors = listOf(BaseError(404, "Training course not found")) }
            )
        call.respond(CommonModel<Any>().also { model ->
            model.status = 1
            model.result = course
        })
    }

    delete("/diary/training-courses/{id}") {
        val userId = call.principal<JWTPrincipal>()?.payload?.getClaim("userId")?.asString()
            ?: return@delete call.respond(HttpStatusCode.Unauthorized, unauthorized())
        val id = call.parameters["id"]?.toLongOrNull()
            ?: return@delete call.respond(HttpStatusCode.BadRequest, badRequest("id is required"))
        service.markDeleted(id, userId)
        call.respond(CommonModel<Any>().also { it.status = 1 })
    }
}
