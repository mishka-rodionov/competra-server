package com.competra.data.services

import com.competra.data.database.entity.diary.BikeDetails
import com.competra.data.database.entity.diary.RunDetails
import com.competra.data.database.entity.diary.SkiDetails
import com.competra.data.database.entity.diary.Workouts
import com.competra.data.requests.diary.WorkoutRequest
import com.competra.data.response.diary.BikeDetailsResponse
import com.competra.data.response.diary.RunDetailsResponse
import com.competra.data.response.diary.SkiDetailsResponse
import com.competra.data.response.diary.WorkoutResponse
import com.competra.domain.diary.HeartRateCodec
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.selectAll
import com.competra.data.database.ioTransaction
import org.jetbrains.exposed.v1.jdbc.update

/**
 * Тренировочный дневник — независимый домен без конфликт-резолвинга (в отличие от
 * orienteering-сервисов): тренировки всегда однопользовательские, поэтому upsert всегда
 * перезаписывает запись владельца (last-write-wins), без сравнения updatedAt и без 409.
 */
class DiaryWorkoutService {

    suspend fun upsertAll(userId: String, requests: List<WorkoutRequest>): List<WorkoutResponse> = dbQuery {
        val now = System.currentTimeMillis()
        requests.map { req -> upsertOne(userId, req, now) }
    }

    private fun upsertOne(userId: String, req: WorkoutRequest, now: Long): WorkoutResponse {
        val existing = req.workoutId?.let { id ->
            Workouts.selectAll().where { (Workouts.id eq id) and (Workouts.userId eq userId) }.singleOrNull()
        }

        val heartRate = heartRateOf(req)

        val workoutId = if (existing != null) {
            Workouts.update({ (Workouts.id eq existing[Workouts.id]) and (Workouts.userId eq userId) }) {
                it[sportType] = req.sportType
                it[status] = req.status
                it[scheduledDate] = req.scheduledDate
                it[startedAt] = req.startedAt
                it[durationSeconds] = req.durationSeconds
                it[distanceMeters] = req.distanceMeters
                it[elevationGainMeters] = req.elevationGainMeters
                it[notes] = req.notes
                it[track] = req.trackEncoded
                it[hrTrack] = heartRate.encoded
                it[avgHeartRate] = heartRate.avg
                it[maxHeartRate] = heartRate.max
                it[updatedAt] = now
            }
            existing[Workouts.id]
        } else {
            Workouts.insert {
                it[Workouts.userId] = userId
                it[sportType] = req.sportType
                it[status] = req.status
                it[scheduledDate] = req.scheduledDate
                it[startedAt] = req.startedAt
                it[durationSeconds] = req.durationSeconds
                it[distanceMeters] = req.distanceMeters
                it[elevationGainMeters] = req.elevationGainMeters
                it[notes] = req.notes
                it[track] = req.trackEncoded
                it[hrTrack] = heartRate.encoded
                it[avgHeartRate] = heartRate.avg
                it[maxHeartRate] = heartRate.max
                it[updatedAt] = now
            } get Workouts.id
        }

        upsertDetails(workoutId, req)

        return Workouts.selectAll().where { Workouts.id eq workoutId }.single().toResponse()
    }

    private data class StoredHeartRate(val encoded: String?, val avg: Int?, val max: Int?)

    /**
     * Пульс к сохранению. Агрегаты пересчитываются по самой строке пульса, когда она есть: клиент
     * мог прислать их пустыми или неправдоподобными. Без строки — агрегаты как прислал клиент, если
     * они в допустимом диапазоне (ручной ввод в будущем).
     */
    private fun heartRateOf(req: WorkoutRequest): StoredHeartRate {
        val encoded = req.heartRateEncoded?.takeIf { it.isNotBlank() }
        if (encoded != null) {
            val aggregates = HeartRateCodec.aggregates(HeartRateCodec.decode(req.startedAt ?: 0L, encoded))
            if (aggregates != null) return StoredHeartRate(encoded, aggregates.avgBpm, aggregates.maxBpm)
        }
        val valid = HeartRateCodec.MIN_VALID_BPM..HeartRateCodec.MAX_VALID_BPM
        return StoredHeartRate(
            encoded = null,
            avg = req.avgHeartRate?.takeIf { it in valid },
            max = req.maxHeartRate?.takeIf { it in valid }
        )
    }

    private fun upsertDetails(workoutId: Long, req: WorkoutRequest) {
        @Suppress("DEPRECATION")
        RunDetails.deleteWhere { RunDetails.workoutId eq workoutId }
        @Suppress("DEPRECATION")
        BikeDetails.deleteWhere { BikeDetails.workoutId eq workoutId }
        @Suppress("DEPRECATION")
        SkiDetails.deleteWhere { SkiDetails.workoutId eq workoutId }

        req.runDetails?.let { details ->
            RunDetails.insert {
                it[RunDetails.workoutId] = workoutId
                it[cadenceSpm] = details.cadenceSpm
            }
        }
        req.bikeDetails?.let { details ->
            BikeDetails.insert {
                it[BikeDetails.workoutId] = workoutId
                it[cadenceRpm] = details.cadenceRpm
                it[powerWatts] = details.powerWatts
            }
        }
        req.skiDetails?.let { details ->
            SkiDetails.insert {
                it[SkiDetails.workoutId] = workoutId
                it[style] = details.style
            }
        }
    }

    suspend fun getByUser(userId: String): List<WorkoutResponse> = dbQuery {
        Workouts.selectAll().where { Workouts.userId eq userId }.map { it.toResponse() }
    }

    suspend fun deleteById(id: Long, userId: String): Boolean = dbQuery {
        @Suppress("DEPRECATION")
        Workouts.deleteWhere { (Workouts.id eq id) and (Workouts.userId eq userId) } > 0
    }

    private fun ResultRow.toResponse(): WorkoutResponse {
        val workoutId = this[Workouts.id]
        val run = RunDetails.selectAll().where { RunDetails.workoutId eq workoutId }.singleOrNull()
        val bike = BikeDetails.selectAll().where { BikeDetails.workoutId eq workoutId }.singleOrNull()
        val ski = SkiDetails.selectAll().where { SkiDetails.workoutId eq workoutId }.singleOrNull()

        return WorkoutResponse(
            id = workoutId,
            sportType = this[Workouts.sportType],
            status = this[Workouts.status],
            scheduledDate = this[Workouts.scheduledDate],
            startedAt = this[Workouts.startedAt],
            durationSeconds = this[Workouts.durationSeconds],
            distanceMeters = this[Workouts.distanceMeters],
            elevationGainMeters = this[Workouts.elevationGainMeters],
            notes = this[Workouts.notes],
            trackEncoded = this[Workouts.track],
            heartRateEncoded = this[Workouts.hrTrack],
            avgHeartRate = this[Workouts.avgHeartRate],
            maxHeartRate = this[Workouts.maxHeartRate],
            runDetails = run?.let { RunDetailsResponse(cadenceSpm = it[RunDetails.cadenceSpm]) },
            bikeDetails = bike?.let {
                BikeDetailsResponse(cadenceRpm = it[BikeDetails.cadenceRpm], powerWatts = it[BikeDetails.powerWatts])
            },
            skiDetails = ski?.let { SkiDetailsResponse(style = it[SkiDetails.style]) },
            updatedAt = this[Workouts.updatedAt]
        )
    }

    private suspend fun <T> dbQuery(block: suspend () -> T): T =
        ioTransaction { block() }
}
