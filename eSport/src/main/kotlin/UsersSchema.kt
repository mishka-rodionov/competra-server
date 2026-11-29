package com.competra

import com.competra.data.database.entity.VerificationCodes
import com.competra.domain.user.Gender
import kotlinx.serialization.Serializable
import org.jetbrains.exposed.v1.core.*
import org.jetbrains.exposed.v1.jdbc.*
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.javatime.datetime
import com.competra.data.database.ioTransaction
import org.jetbrains.exposed.v1.jdbc.transactions.transaction
import java.util.Date

@Serializable
data class UserEntity(
    val id: String,
    val firstName: String,
    val lastName: String,
    val middleName: String?, // отчество
    val birthDate: String,
//    val gender: Gender,
    val photo: String,
    val phoneNumber: String?,
    val email: String,
    val avatarCropX: Double? = null,
    val avatarCropY: Double? = null,
    val avatarCropWidth: Double? = null,
    val avatarCropHeight: Double? = null,
    val privacyAcceptedAt: Long? = null,
    /** Пол пользователя; null — не указан (пользователи, зарегистрированные до появления поля). */
    val gender: Gender? = null,
    /** ЧСС макс, уд/мин; null — не задана (зоны считаются по оценке от возраста). */
    val maxHeartRate: Int? = null,
    /** ЧСС покоя, уд/мин; null — не задана (зоны в процентах от ЧСС макс). */
    val restingHeartRate: Int? = null,
)

class UserService(database: Database) {
    object Users : Table() {
        val id = varchar("id", length = 200)
        val email = varchar("email", length = 50)
        val firstName = varchar("first_name", length = 100)
        val lastName = varchar("last_name", length = 100)
        val middleName = varchar("middle_name", length = 100)
        val birthDate = varchar("birth_date", length = 20)
//        val gender: Gender,
        val photo = varchar("photo", length = 300)
        val phoneNumber = varchar("phone_number", length = 20)
        val avatarCropX = double("avatar_crop_x").nullable()
        val avatarCropY = double("avatar_crop_y").nullable()
        val avatarCropWidth = double("avatar_crop_width").nullable()
        val avatarCropHeight = double("avatar_crop_height").nullable()
        val privacyAcceptedAt = long("privacy_accepted_at").nullable()
        val gender = enumerationByName("gender", 10, Gender::class).nullable()
        val maxHeartRate = integer("max_heart_rate").nullable()
        val restingHeartRate = integer("resting_heart_rate").nullable()

        override val primaryKey = PrimaryKey(id)
    }

    init {
        transaction(database) {
            SchemaUtils.create(Users, VerificationCodes)
        }
    }

    suspend fun create(user: UserEntity): String = dbQuery {
        Users.insert {
            it[id] = user.id
            it[firstName] = user.firstName
            it[lastName] = user.lastName
            it[middleName] = user.middleName ?: ""
            it[birthDate] = user.birthDate
            it[photo] = user.photo
            it[phoneNumber] = user.phoneNumber ?: ""
            it[email] = user.email
            it[avatarCropX] = user.avatarCropX
            it[avatarCropY] = user.avatarCropY
            it[avatarCropWidth] = user.avatarCropWidth
            it[avatarCropHeight] = user.avatarCropHeight
            it[privacyAcceptedAt] = user.privacyAcceptedAt
            it[gender] = user.gender
            it[maxHeartRate] = user.maxHeartRate
            it[restingHeartRate] = user.restingHeartRate
        }[Users.id]
    }

    suspend fun read(id: String): UserEntity? {
        return dbQuery {
            Users.selectAll()
                .where { Users.id eq id }
                .map { UserEntity(
                    email = it[Users.email],
                    id = it[Users.id],
                    firstName = it[Users.firstName],
                    lastName = it[Users.lastName],
                    middleName = it[Users.middleName],
                    birthDate = it[Users.birthDate],
//                    gender = it[Users.gender],
                    photo = it[Users.photo],
                    phoneNumber = it[Users.phoneNumber],
                    avatarCropX = it[Users.avatarCropX],
                    avatarCropY = it[Users.avatarCropY],
                    avatarCropWidth = it[Users.avatarCropWidth],
                    avatarCropHeight = it[Users.avatarCropHeight],
                    privacyAcceptedAt = it[Users.privacyAcceptedAt],
                    gender = it[Users.gender],
                    maxHeartRate = it[Users.maxHeartRate],
                    restingHeartRate = it[Users.restingHeartRate],
                ) }
                .singleOrNull()
        }
    }

    suspend fun update(id: String, user: UserEntity) {
        dbQuery {
            Users.update({ Users.id eq id }) {
                it[firstName] = user.firstName
                it[lastName] = user.lastName
                it[middleName] = user.middleName ?: ""
                it[birthDate] = user.birthDate
                it[photo] = user.photo
                it[phoneNumber] = user.phoneNumber ?: ""
                it[email] = user.email
                it[avatarCropX] = user.avatarCropX
                it[avatarCropY] = user.avatarCropY
                it[avatarCropWidth] = user.avatarCropWidth
                it[avatarCropHeight] = user.avatarCropHeight
                it[privacyAcceptedAt] = user.privacyAcceptedAt
                it[gender] = user.gender
                it[maxHeartRate] = user.maxHeartRate
                it[restingHeartRate] = user.restingHeartRate
            }
        }
    }

    suspend fun delete(id: String) {
        dbQuery {
            Users.deleteWhere { Users.id.eq(id) }
        }
    }

    private suspend fun <T> dbQuery(block: suspend () -> T): T =
        ioTransaction {
            addLogger(Slf4jSqlDebugLogger)
            block()
        }
}

