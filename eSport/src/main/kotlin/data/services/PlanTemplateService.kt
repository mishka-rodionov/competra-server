package com.competra.data.services

import com.competra.data.database.entity.diary.PlanTemplates
import com.competra.data.database.ioTransaction
import com.competra.data.requests.diary.PlanTemplateRequest
import com.competra.data.requests.diary.TemplateSessionDto
import com.competra.data.response.diary.PlanTemplateResponse
import com.competra.domain.diary.PlannedSessions as PlanRules
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import io.ktor.server.plugins.BadRequestException
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update

/**
 * Шаблоны недели плана (этап 3д). «Заполнить из шаблона» и «Копировать неделю» — клиентские операции над
 * плановыми, здесь только хранение шаблонов. Без 409, удаление мягкое и побеждает.
 */
class PlanTemplateService {

    private val gson = Gson()
    private val listType = object : TypeToken<List<TemplateSessionDto>>() {}.type

    /** Сохраняет шаблоны; ответ — в том же порядке. Пустое название — 400. */
    suspend fun upsertAll(userId: String, requests: List<PlanTemplateRequest>): List<PlanTemplateResponse> = ioTransaction {
        val now = System.currentTimeMillis()
        requests.map { req ->
            val title = PlanRules.titleOf(req.title) ?: throw BadRequestException("title is required")
            val sessionsJson = gson.toJson(normalized(req.sessions.orEmpty()))
            val existing = req.planTemplateId?.let { id ->
                PlanTemplates.selectAll().where { (PlanTemplates.id eq id) and (PlanTemplates.userId eq userId) }.singleOrNull()
            }
            if (existing != null && existing[PlanTemplates.isDeleted]) return@map existing.toResponse()
            val id = if (existing != null) {
                PlanTemplates.update({ PlanTemplates.id eq existing[PlanTemplates.id] }) {
                    it[PlanTemplates.title] = title
                    it[sessions] = sessionsJson
                    it[updatedAt] = now
                }
                existing[PlanTemplates.id]
            } else {
                PlanTemplates.insert {
                    it[PlanTemplates.userId] = userId
                    it[authorUserId] = userId
                    it[PlanTemplates.title] = title
                    it[sessions] = sessionsJson
                    it[updatedAt] = now
                } get PlanTemplates.id
            }
            PlanTemplates.selectAll().where { PlanTemplates.id eq id }.single().toResponse()
        }
    }

    /** Шаблоны пользователя, **включая удалённые**. */
    suspend fun getByUser(userId: String): List<PlanTemplateResponse> = ioTransaction {
        PlanTemplates.selectAll().where { PlanTemplates.userId eq userId }.orderBy(PlanTemplates.id).map { it.toResponse() }
    }

    /** Мягко удаляет шаблон. */
    suspend fun markDeleted(id: Long, userId: String): Boolean = ioTransaction {
        PlanTemplates.update({ (PlanTemplates.id eq id) and (PlanTemplates.userId eq userId) }) {
            it[isDeleted] = true
            it[updatedAt] = System.currentTimeMillis()
        } > 0
    }

    private fun ResultRow.toResponse() = PlanTemplateResponse(
        id = this[PlanTemplates.id],
        title = this[PlanTemplates.title],
        sessions = runCatching { gson.fromJson<List<TemplateSessionDto>>(this[PlanTemplates.sessions], listType) }.getOrNull().orEmpty(),
        isDeleted = this[PlanTemplates.isDeleted],
        updatedAt = this[PlanTemplates.updatedAt]
    )

    companion object {
        /** Не больше 50 плановых в шаблоне. */
        const val MAX_SESSIONS = 50

        /**
         * Плановые шаблона по правилам плановой: день недели 1–7 и вид спорта обязательны (иначе отбрасывается),
         * тип незнакомый — OTHER, цели вне диапазонов — не заданы; по дню и порядку.
         */
        fun normalized(sessions: List<TemplateSessionDto>): List<TemplateSessionDto> = sessions
            .filter { it.dayOfWeek in 1..7 && !it.sportType.isNullOrBlank() }
            .take(MAX_SESSIONS)
            .map { s ->
                val intensity = PlanRules.targetIntensityOf(s.targetIntensityType, s.targetIntensityValue)
                TemplateSessionDto(
                    dayOfWeek = s.dayOfWeek,
                    sortOrder = s.sortOrder ?: 0,
                    sportType = s.sportType!!.trim().take(20),
                    workoutType = PlanRules.plannedWorkoutTypeOf(s.workoutType).name,
                    title = PlanRules.titleOf(s.title),
                    description = PlanRules.descriptionOf(s.description),
                    targetDurationSeconds = PlanRules.targetDurationOf(s.targetDurationSeconds),
                    targetDistanceMeters = PlanRules.targetDistanceOf(s.targetDistanceMeters),
                    targetIntensityType = intensity?.type?.name,
                    targetIntensityValue = intensity?.value
                )
            }
            .sortedWith(compareBy({ it.dayOfWeek }, { it.sortOrder }))
    }
}
