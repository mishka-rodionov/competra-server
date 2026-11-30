package com.competra.data.routing

import com.competra.data.requests.diary.PlannedSessionRequest
import com.competra.data.requests.diary.TrainingCourseRequest
import com.competra.data.requests.diary.WorkoutRequest
import com.competra.data.response.base.BaseError
import com.competra.data.response.base.CommonModel
import com.competra.data.services.DiaryWorkoutService
import com.competra.data.services.PlannedSessionService
import com.competra.data.services.RaceResultService
import com.competra.data.services.SeasonService
import com.competra.data.services.PlanTemplateService
import com.competra.data.requests.diary.PlanTemplateRequest
import com.competra.data.requests.diary.SeasonRequest
import com.competra.data.requests.diary.TrainingBlockRequest
import com.competra.data.services.TrainingCourseService
import com.competra.data.response.diary.WorkoutImportResponse
import com.competra.data.response.diary.toDraftResponse
import com.competra.domain.diary.fileimport.ImportDefaults
import com.competra.domain.diary.fileimport.WorkoutFileImporter
import com.competra.domain.diary.fileimport.WorkoutImportResult
import io.ktor.http.*
import io.ktor.http.content.PartData
import io.ktor.http.content.forEachPart
import io.ktor.utils.io.toByteArray
import io.ktor.server.application.*
import io.ktor.server.auth.*
import io.ktor.server.auth.jwt.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import com.competra.domain.diary.PlannedSessions as PlanRules

/**
 * Роуты тренировочного дневника. Вызывается из уже аутентифицированного блока
 * (см. `Routing.kt` — рядом с `orienteeringRoutes`/`deviceRoutes`). В отличие от
 * orienteering — без server-wins/409: тренировки всегда однопользовательские,
 * upsert просто перезаписывает запись владельца.
 */
fun Route.diaryRoutes(
    diaryWorkoutService: DiaryWorkoutService,
    trainingCourseService: TrainingCourseService,
    plannedSessionService: PlannedSessionService,
    raceResultService: RaceResultService,
    seasonService: SeasonService,
    planTemplateService: PlanTemplateService
) {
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
        // Надгробия удалённых — только по явному запросу (синк телефона): старые клиенты поля isDeleted не знают.
        val includeDeleted = call.request.queryParameters["includeDeleted"]?.toBooleanStrictOrNull() ?: false
        val result = diaryWorkoutService.getByUser(userId, includeDeleted)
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

    importRoutes()
    trainingCourseRoutes(trainingCourseService)
    plannedSessionRoutes(plannedSessionService)
    raceResultRoutes(raceResultService)
    seasonRoutes(seasonService)
    planTemplateRoutes(planTemplateService)
}

/**
 * Импорт тренировки из файла FIT / GPX / TCX для веба (этап 4а, спека `training-plan-stages-3-4.md`, раздел 6.4):
 * multipart с полем `file` до 20 МБ → черновики тренировок, **ничего не сохраняется**. Разбор — тот же, что на
 * телефоне (`domain/diary/fileimport/`). Ошибка разбора — 422 с кодом в `errors[0].message`: UNSUPPORTED_FORMAT /
 * CORRUPTED / NO_TIME / NO_ACTIVITY; больше 20 МБ — 413 FILE_TOO_LARGE; без файла — 400.
 */
internal fun Route.importRoutes() {
    post("/diary/import") {
        call.principal<JWTPrincipal>()?.payload?.getClaim("userId")?.asString()
            ?: return@post call.respond(
                HttpStatusCode.Unauthorized,
                CommonModel<Any>().also { it.status = 0; it.errors = listOf(BaseError(401, "Unauthorized")) }
            )
        val tooLarge = CommonModel<Any>().also { it.status = 0; it.errors = listOf(BaseError(413, "FILE_TOO_LARGE")) }
        val declared = call.request.contentLength()
        if (declared != null && declared > ImportDefaults.MAX_FILE_BYTES + MULTIPART_OVERHEAD_BYTES) {
            return@post call.respond(HttpStatusCode.PayloadTooLarge, tooLarge)
        }
        var bytes: ByteArray? = null
        val read = runCatching {
            call.receiveMultipart(formFieldLimit = ImportDefaults.MAX_FILE_BYTES + 1).forEachPart { part ->
                if (part is PartData.FileItem && bytes == null) bytes = part.provider().toByteArray()
                part.release()
            }
        }
        val file = bytes
        if (read.isFailure || (file != null && file.size > ImportDefaults.MAX_FILE_BYTES)) {
            return@post call.respond(HttpStatusCode.PayloadTooLarge, tooLarge)
        }
        if (file == null) {
            return@post call.respond(
                HttpStatusCode.BadRequest,
                CommonModel<Any>().also { it.status = 0; it.errors = listOf(BaseError(400, "file is required")) }
            )
        }
        when (val result = WorkoutFileImporter.parse(file)) {
            is WorkoutImportResult.Success -> call.respond(CommonModel<Any>().also { model ->
                model.status = 1
                model.result = WorkoutImportResponse(format = result.format.name, workouts = result.workouts.map { it.toDraftResponse() })
            })
            is WorkoutImportResult.Failure -> call.respond(
                HttpStatusCode.UnprocessableEntity,
                CommonModel<Any>().also { it.status = 0; it.errors = listOf(BaseError(422, result.reason.name)) }
            )
        }
    }
}

/** Запас на заголовки multipart сверх 20 МБ файла. */
private const val MULTIPART_OVERHEAD_BYTES = 64L * 1024

/** Шаблоны недели (этап 3д). Только свои, без 409, удаление мягкое, GET — с удалёнными. */
private fun Route.planTemplateRoutes(service: PlanTemplateService) {
    post("/diary/plan-templates") {
        val userId = call.principal<JWTPrincipal>()?.payload?.getClaim("userId")?.asString()
            ?: return@post call.respond(HttpStatusCode.Unauthorized, unauthorized())
        val result = service.upsertAll(userId, call.receive<List<PlanTemplateRequest>>())
        call.respond(CommonModel<Any>().also { it.status = 1; it.result = result })
    }
    get("/diary/plan-templates") {
        val userId = call.principal<JWTPrincipal>()?.payload?.getClaim("userId")?.asString()
            ?: return@get call.respond(HttpStatusCode.Unauthorized, unauthorized())
        call.respond(CommonModel<Any>().also { it.status = 1; it.result = service.getByUser(userId) })
    }
    delete("/diary/plan-templates/{id}") {
        val userId = call.principal<JWTPrincipal>()?.payload?.getClaim("userId")?.asString()
            ?: return@delete call.respond(HttpStatusCode.Unauthorized, unauthorized())
        val id = call.parameters["id"]?.toLongOrNull()
            ?: return@delete call.respond(HttpStatusCode.BadRequest, badRequest("id is required"))
        service.markDeleted(id, userId)
        call.respond(CommonModel<Any>().also { it.status = 1 })
    }
}

/** Сезоны и блоки плана (этап 3а). Только свои, без 409, удаление мягкое, GET — с удалёнными. */
private fun Route.seasonRoutes(service: SeasonService) {
    post("/diary/seasons") {
        val userId = call.principal<JWTPrincipal>()?.payload?.getClaim("userId")?.asString()
            ?: return@post call.respond(HttpStatusCode.Unauthorized, unauthorized())
        val result = service.upsertSeasons(userId, call.receive<List<SeasonRequest>>())
        call.respond(CommonModel<Any>().also { it.status = 1; it.result = result })
    }
    get("/diary/seasons") {
        val userId = call.principal<JWTPrincipal>()?.payload?.getClaim("userId")?.asString()
            ?: return@get call.respond(HttpStatusCode.Unauthorized, unauthorized())
        call.respond(CommonModel<Any>().also { it.status = 1; it.result = service.getSeasons(userId) })
    }
    delete("/diary/seasons/{id}") {
        val userId = call.principal<JWTPrincipal>()?.payload?.getClaim("userId")?.asString()
            ?: return@delete call.respond(HttpStatusCode.Unauthorized, unauthorized())
        val id = call.parameters["id"]?.toLongOrNull()
            ?: return@delete call.respond(HttpStatusCode.BadRequest, badRequest("id is required"))
        service.deleteSeason(id, userId)
        call.respond(CommonModel<Any>().also { it.status = 1 })
    }
    post("/diary/training-blocks") {
        val userId = call.principal<JWTPrincipal>()?.payload?.getClaim("userId")?.asString()
            ?: return@post call.respond(HttpStatusCode.Unauthorized, unauthorized())
        val result = service.upsertBlocks(userId, call.receive<List<TrainingBlockRequest>>())
        call.respond(CommonModel<Any>().also { it.status = 1; it.result = result })
    }
    get("/diary/training-blocks") {
        val userId = call.principal<JWTPrincipal>()?.payload?.getClaim("userId")?.asString()
            ?: return@get call.respond(HttpStatusCode.Unauthorized, unauthorized())
        val range = call.dateRangeOrNull() ?: return@get call.respond(HttpStatusCode.BadRequest, badRequest("from/to must be YYYY-MM-DD"))
        call.respond(CommonModel<Any>().also { it.status = 1; it.result = service.getBlocks(userId, range.first, range.second) })
    }
    delete("/diary/training-blocks/{id}") {
        val userId = call.principal<JWTPrincipal>()?.payload?.getClaim("userId")?.asString()
            ?: return@delete call.respond(HttpStatusCode.Unauthorized, unauthorized())
        val id = call.parameters["id"]?.toLongOrNull()
            ?: return@delete call.respond(HttpStatusCode.BadRequest, badRequest("id is required"))
        service.deleteBlock(id, userId)
        call.respond(CommonModel<Any>().also { it.status = 1 })
    }
}

/** Результаты пользователя по соревнованиям Competra (этап 3в): только свои, только опубликованные. */
private fun Route.raceResultRoutes(service: RaceResultService) {
    get("/diary/race-results") {
        val userId = call.principal<JWTPrincipal>()?.payload?.getClaim("userId")?.asString()
            ?: return@get call.respond(HttpStatusCode.Unauthorized, unauthorized())
        val range = call.dateRangeOrNull() ?: return@get call.respond(HttpStatusCode.BadRequest, badRequest("from/to must be YYYY-MM-DD"))
        call.respond(CommonModel<Any>().also { model ->
            model.status = 1
            model.result = service.getByUser(userId, range.first, range.second)
        })
    }
}

/** Необязательные `from` / `to` (`YYYY-MM-DD`); `null` — неверный формат. */
internal fun ApplicationCall.dateRangeOrNull(): Pair<String?, String?>? {
    val fromParam = request.queryParameters["from"]
    val toParam = request.queryParameters["to"]
    val from = fromParam?.let { PlanRules.plannedDateOf(it) }
    val to = toParam?.let { PlanRules.plannedDateOf(it) }
    if ((fromParam != null && from == null) || (toParam != null && to == null)) return null
    return from to to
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

/**
 * Плановые тренировки (план и факт, этап 2 `training-plan.md`). Только свои: каждый запрос ограничен
 * userId из токена. Без 409 (last-write-wins), удаление мягкое.
 */
private fun Route.plannedSessionRoutes(service: PlannedSessionService) {
    post("/diary/planned-sessions") {
        val userId = call.principal<JWTPrincipal>()?.payload?.getClaim("userId")?.asString()
            ?: return@post call.respond(HttpStatusCode.Unauthorized, unauthorized())
        val requests = call.receive<List<PlannedSessionRequest>>()
        val result = service.upsertAll(userId, requests)
        call.respond(CommonModel<Any>().also { model ->
            model.status = 1
            model.result = result
        })
    }

    get("/diary/planned-sessions") {
        val userId = call.principal<JWTPrincipal>()?.payload?.getClaim("userId")?.asString()
            ?: return@get call.respond(HttpStatusCode.Unauthorized, unauthorized())
        val fromParam = call.request.queryParameters["from"]
        val toParam = call.request.queryParameters["to"]
        val from = fromParam?.let { PlanRules.plannedDateOf(it) }
        val to = toParam?.let { PlanRules.plannedDateOf(it) }
        if ((fromParam != null && from == null) || (toParam != null && to == null)) {
            return@get call.respond(HttpStatusCode.BadRequest, badRequest("from/to must be YYYY-MM-DD"))
        }
        val result = service.getByUser(userId, from, to)
        call.respond(CommonModel<Any>().also { model ->
            model.status = 1
            model.result = result
        })
    }

    delete("/diary/planned-sessions/{id}") {
        val userId = call.principal<JWTPrincipal>()?.payload?.getClaim("userId")?.asString()
            ?: return@delete call.respond(HttpStatusCode.Unauthorized, unauthorized())
        val id = call.parameters["id"]?.toLongOrNull()
            ?: return@delete call.respond(HttpStatusCode.BadRequest, badRequest("id is required"))
        service.markDeleted(id, userId)
        call.respond(CommonModel<Any>().also { it.status = 1 })
    }
}
