package com.competra.data.services

import com.competra.data.database.entity.Competitions
import com.competra.data.database.entity.OrienteeringParticipants
import com.competra.data.database.entity.diary.PlannedSessions
import com.competra.data.database.entity.diary.Workouts
import com.competra.domain.diary.RaceDiary
import com.competra.domain.diary.RacePriority
import com.competra.domain.diary.WorkoutType
import com.competra.domain.diary.PlannedSessions as PlanRules
import org.jetbrains.exposed.v1.core.ResultRow
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.isNotNull
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll
import org.jetbrains.exposed.v1.jdbc.update
import java.time.LocalDate
import java.time.ZoneId

/**
 * Старты Competra в плане дневника (спека `training-plan-stages-3-4.md`, раздел 5.1). Регистрация на
 * соревнование становится плановой `RACE` (приоритет B), по одной на день многодневного соревнования.
 * Плановые создаёт **сервер** — одинаково для регистрации с Android, из веба и организатором.
 *
 * Все функции вызываются внутри уже открытой транзакции сервиса, который меняет участника или соревнование.
 * Только для соревнований, которые ещё не закончились: прошедшие (оцифровка протоколов) план не засоряют.
 */
internal object RacePlans {

    private const val SPORT_ORIENTEERING = "ORIENTEERING"

    /**
     * Плановые пользователя на дни соревнования. Нет строки — создаётся; есть удалённая — восстанавливается
     * только при [restoreDeleted] (повторная регистрация после отмены). Удалённую спортсменом плановую перевод
     * при старте и перенос дат не возвращают. Возвращает число созданных или восстановленных.
     */
    fun ensureForUser(
        userId: String,
        competitionId: String,
        now: Long,
        restoreDeleted: Boolean,
        today: (ZoneId) -> LocalDate = { LocalDate.now(it) }
    ): Int {
        val comp = Competitions.selectAll().where { Competitions.id eq competitionId }.singleOrNull() ?: return 0
        val zone = RaceDiary.zoneOf(comp[Competitions.timeZoneId])
        val days = RaceDiary.raceDays(comp[Competitions.startDate], comp[Competitions.endDate], zone)
        if (days.last().isBefore(today(zone))) return 0

        var changed = 0
        days.forEachIndexed { index, date ->
            val title = titleOf(comp[Competitions.title], index, days.size)
            val existing = PlannedSessions.selectAll()
                .where {
                    (PlannedSessions.userId eq userId) and (PlannedSessions.sourceCompetitionId eq competitionId) and
                        (PlannedSessions.sourceDay eq index)
                }
                .singleOrNull()
            when {
                existing == null -> {
                    PlannedSessions.insert {
                        it[PlannedSessions.userId] = userId
                        it[authorUserId] = userId
                        it[plannedDate] = date.toString()
                        it[sportType] = SPORT_ORIENTEERING
                        it[workoutType] = WorkoutType.RACE.name
                        it[PlannedSessions.title] = title
                        it[racePriority] = RacePriority.B.name
                        it[sourceCompetitionId] = competitionId
                        it[sourceDay] = index
                        it[updatedAt] = now
                    }
                    changed++
                }
                existing[PlannedSessions.isDeleted] -> if (restoreDeleted) {
                    PlannedSessions.update({ PlannedSessions.id eq existing[PlannedSessions.id] }) {
                        it[isDeleted] = false
                        it[plannedDate] = date.toString()
                        it[PlannedSessions.title] = title
                        it[updatedAt] = now
                    }
                    changed++
                }
                existing[PlannedSessions.plannedDate] != date.toString() -> moveTo(existing, date, title, now)
            }
        }
        return changed
    }

    /**
     * Отмена регистрации (или удаление участника, отвязка от аккаунта): мягко удаляет плановые соревнования без
     * привязанной тренировки — привязанные остаются историей. Если у пользователя в соревновании ещё есть
     * участник, ничего не делает.
     */
    fun cancelForUser(userId: String, competitionId: String, now: Long) {
        val stillRegistered = !OrienteeringParticipants.selectAll()
            .where { (OrienteeringParticipants.userId eq userId) and (OrienteeringParticipants.competitionId eq competitionId) }
            .empty()
        if (stillRegistered) return
        activePlans(userId, competitionId).forEach { softDeleteUnlinked(it, now) }
    }

    /**
     * Организатор сменил даты или название соревнования: плановые переносятся на новые дни, лишние дни
     * (соревнование стало короче) мягко удаляются, новые дни добавляются зарегистрированным.
     */
    fun syncCompetition(competitionId: String, now: Long) {
        val comp = Competitions.selectAll().where { Competitions.id eq competitionId }.singleOrNull() ?: return
        val zone = RaceDiary.zoneOf(comp[Competitions.timeZoneId])
        val days = RaceDiary.raceDays(comp[Competitions.startDate], comp[Competitions.endDate], zone)
        PlannedSessions.selectAll()
            .where { (PlannedSessions.sourceCompetitionId eq competitionId) and (PlannedSessions.isDeleted eq false) }
            .forEach { plan ->
                val day = plan[PlannedSessions.sourceDay] ?: 0
                val date = days.getOrNull(day)
                if (date == null) {
                    softDeleteUnlinked(plan, now)
                } else {
                    val title = titleOf(comp[Competitions.title], day, days.size)
                    if (plan[PlannedSessions.plannedDate] != date.toString() || plan[PlannedSessions.title] != title) {
                        moveTo(plan, date, title, now)
                    }
                }
            }
        registeredUsers(competitionId).forEach { ensureForUser(it, competitionId, now, restoreDeleted = false) }
    }

    /**
     * Перевод при старте сервера: плановые для уже существующих регистраций на будущие соревнования.
     * Идемпотентно — существующие строки (и удалённые) не трогаются. Возвращает число созданных.
     */
    fun migrateExisting(now: Long = System.currentTimeMillis()): Int =
        OrienteeringParticipants.select(OrienteeringParticipants.userId, OrienteeringParticipants.competitionId)
            .where { OrienteeringParticipants.userId.isNotNull() }
            .mapNotNull { row -> row[OrienteeringParticipants.userId]?.takeIf { it.isNotBlank() }?.let { it to row[OrienteeringParticipants.competitionId] } }
            .distinct()
            .sumOf { (userId, competitionId) -> ensureForUser(userId, competitionId, now, restoreDeleted = false) }

    /** Название плановой: название соревнования, у многодневного — с днём. */
    private fun titleOf(competitionTitle: String, day: Int, daysCount: Int): String? {
        val title = if (daysCount > 1) "$competitionTitle · день ${day + 1}" else competitionTitle
        return PlanRules.titleOf(title)
    }

    private fun moveTo(plan: ResultRow, date: LocalDate, title: String?, now: Long) {
        PlannedSessions.update({ PlannedSessions.id eq plan[PlannedSessions.id] }) {
            it[plannedDate] = date.toString()
            it[PlannedSessions.title] = title
            it[updatedAt] = now
        }
    }

    private fun activePlans(userId: String, competitionId: String): List<ResultRow> =
        PlannedSessions.selectAll()
            .where {
                (PlannedSessions.userId eq userId) and (PlannedSessions.sourceCompetitionId eq competitionId) and
                    (PlannedSessions.isDeleted eq false)
            }
            .toList()

    private fun softDeleteUnlinked(plan: ResultRow, now: Long) {
        val linked = !Workouts.selectAll()
            .where { (Workouts.plannedSessionId eq plan[PlannedSessions.id]) and (Workouts.isDeleted eq false) }
            .empty()
        if (linked) return
        PlannedSessions.update({ PlannedSessions.id eq plan[PlannedSessions.id] }) {
            it[isDeleted] = true
            it[updatedAt] = now
        }
    }

    private fun registeredUsers(competitionId: String): List<String> =
        OrienteeringParticipants.select(OrienteeringParticipants.userId)
            .where { (OrienteeringParticipants.competitionId eq competitionId) and OrienteeringParticipants.userId.isNotNull() }
            .mapNotNull { it[OrienteeringParticipants.userId]?.takeIf(String::isNotBlank) }
            .distinct()
}
