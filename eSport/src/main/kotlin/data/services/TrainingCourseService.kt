package com.competra.data.services

import com.competra.data.database.entity.diary.TrainingCourses
import com.competra.data.database.ioTransaction
import com.competra.data.requests.diary.CoursePointDto
import com.competra.data.requests.diary.TrainingCourseRequest
import com.competra.data.response.diary.TrainingCourseResponse
import com.competra.domain.diary.AzimuthTraining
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
 * Тренировочные дистанции азимутной тренировки. Как и тренировки дневника — без конфликт-резолвинга
 * (last-write-wins): дистанция однопользовательская. В этапе 1 читает и пишет только владелец;
 * `club_id` (этап 2 — дистанции тренера для клуба) не заполняется.
 */
class TrainingCourseService {

    private val gson = Gson()
    private val pointsType = object : TypeToken<List<CoursePointDto>>() {}.type

    /** Сохраняет дистанции пользователя; ответ — в том же порядке, что и [requests]. */
    suspend fun upsertAll(userId: String, requests: List<TrainingCourseRequest>): List<TrainingCourseResponse> =
        ioTransaction {
            val now = System.currentTimeMillis()
            requests.map { upsertOne(userId, it, now) }
        }

    private fun upsertOne(userId: String, req: TrainingCourseRequest, now: Long): TrainingCourseResponse {
        val points = sanitizePoints(req.points)
        if (points.size < 2) throw BadRequestException("Тренировочной дистанции нужны хотя бы две точки")
        val name = req.name.trim().ifBlank { "Дистанция" }.take(200)
        val source = AzimuthTraining.courseSourceOf(req.source).name
        val mapUrl = req.mapUrl?.takeIf { it.isNotBlank() }?.take(500)

        val existing = req.trainingCourseId?.let { id ->
            TrainingCourses.selectAll()
                .where { (TrainingCourses.id eq id) and (TrainingCourses.userId eq userId) }
                .singleOrNull()
        }

        val id = if (existing != null) {
            TrainingCourses.update({ TrainingCourses.id eq existing[TrainingCourses.id] }) {
                it[TrainingCourses.name] = name
                it[TrainingCourses.points] = gson.toJson(points)
                it[TrainingCourses.mapUrl] = mapUrl
                it[mapTopLeftLat] = req.mapTopLeftLat
                it[mapTopLeftLng] = req.mapTopLeftLng
                it[mapTopRightLat] = req.mapTopRightLat
                it[mapTopRightLng] = req.mapTopRightLng
                it[mapBottomRightLat] = req.mapBottomRightLat
                it[mapBottomRightLng] = req.mapBottomRightLng
                it[TrainingCourses.courseSource] = source
                it[sourceDistanceId] = req.sourceDistanceId
                it[isDeleted] = false
                it[updatedAt] = now
            }
            existing[TrainingCourses.id]
        } else {
            TrainingCourses.insert {
                it[TrainingCourses.userId] = userId
                it[TrainingCourses.name] = name
                it[TrainingCourses.points] = gson.toJson(points)
                it[TrainingCourses.mapUrl] = mapUrl
                it[mapTopLeftLat] = req.mapTopLeftLat
                it[mapTopLeftLng] = req.mapTopLeftLng
                it[mapTopRightLat] = req.mapTopRightLat
                it[mapTopRightLng] = req.mapTopRightLng
                it[mapBottomRightLat] = req.mapBottomRightLat
                it[mapBottomRightLng] = req.mapBottomRightLng
                it[TrainingCourses.courseSource] = source
                it[sourceDistanceId] = req.sourceDistanceId
                it[updatedAt] = now
            } get TrainingCourses.id
        }
        return TrainingCourses.selectAll().where { TrainingCourses.id eq id }.single().toResponse()
    }

    /** Отбрасывает точки с неверными координатами и обрезает подписи и число точек. */
    private fun sanitizePoints(points: List<CoursePointDto>): List<CoursePointDto> =
        points
            .filter { AzimuthTraining.isValidPoint(it.latitude, it.longitude) }
            .take(AzimuthTraining.MAX_COURSE_POINTS)
            .mapIndexed { index, point ->
                point.copy(label = point.label.trim().ifBlank { "$index" }.take(AzimuthTraining.MAX_LABEL_LENGTH))
            }

    /** Все дистанции владельца, включая удалённые (`isDeleted`) — по ним клиенты синхронизируют удаление. */
    suspend fun getByUser(userId: String): List<TrainingCourseResponse> = ioTransaction {
        TrainingCourses.selectAll().where { TrainingCourses.userId eq userId }.map { it.toResponse() }
    }

    /** Дистанция владельца по id (и удалённая — для разбора старой тренировки); чужая — `null`. */
    suspend fun getById(id: Long, userId: String): TrainingCourseResponse? = ioTransaction {
        TrainingCourses.selectAll()
            .where { (TrainingCourses.id eq id) and (TrainingCourses.userId eq userId) }
            .singleOrNull()
            ?.toResponse()
    }

    /** Мягко удаляет дистанцию владельца: разборы тренировок по ней остаются. */
    suspend fun markDeleted(id: Long, userId: String): Boolean = ioTransaction {
        TrainingCourses.update({ (TrainingCourses.id eq id) and (TrainingCourses.userId eq userId) }) {
            it[isDeleted] = true
            it[updatedAt] = System.currentTimeMillis()
        } > 0
    }

    private fun ResultRow.toResponse(): TrainingCourseResponse = TrainingCourseResponse(
        id = this[TrainingCourses.id],
        name = this[TrainingCourses.name],
        points = runCatching { gson.fromJson<List<CoursePointDto>>(this[TrainingCourses.points], pointsType) }
            .getOrNull().orEmpty(),
        mapUrl = this[TrainingCourses.mapUrl],
        mapTopLeftLat = this[TrainingCourses.mapTopLeftLat],
        mapTopLeftLng = this[TrainingCourses.mapTopLeftLng],
        mapTopRightLat = this[TrainingCourses.mapTopRightLat],
        mapTopRightLng = this[TrainingCourses.mapTopRightLng],
        mapBottomRightLat = this[TrainingCourses.mapBottomRightLat],
        mapBottomRightLng = this[TrainingCourses.mapBottomRightLng],
        source = this[TrainingCourses.courseSource],
        sourceDistanceId = this[TrainingCourses.sourceDistanceId],
        clubId = this[TrainingCourses.clubId],
        isDeleted = this[TrainingCourses.isDeleted],
        updatedAt = this[TrainingCourses.updatedAt]
    )
}
