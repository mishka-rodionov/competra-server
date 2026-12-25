package com.competra.data.database.entity

import org.jetbrains.exposed.v1.core.ReferenceOption
import org.jetbrains.exposed.v1.core.Table

/**
 * Заходы соревнования (docs/specs/labyrinth.md). Общая сущность: соревнование без заходов работает
 * как раньше. id — клиентский UUID (Android создаёт заходы офлайн).
 */
object CompetitionRuns : Table("competition_runs") {
    val id = varchar("id", 36)
    val competitionId = varchar("competition_id", 36)
        .references(Competitions.id, onDelete = ReferenceOption.CASCADE)

    /** Порядок захода: 1, 2, 3… */
    val orderIndex = integer("order_index")
    val title = varchar("title", 100)

    /** Идёт ли заход в итог (разминочный или показательный — false). */
    val counted = bool("counted").default(true)
    val isDeleted = bool("is_deleted").default(false)
    val updatedAt = long("updated_at").default(0L)

    override val primaryKey = PrimaryKey(id)
}

/**
 * Сетка «группа × заход → дистанция». Отсутствующая пара — группа в этом заходе не бежит.
 * У соревнования с заходами `participant_groups.distance_id` не используется.
 */
object RunGroupDistances : Table("run_group_distances") {
    val runId = varchar("run_id", 36).references(CompetitionRuns.id, onDelete = ReferenceOption.CASCADE)
    val groupId = long("group_id")
    val distanceId = long("distance_id")
    val competitionId = varchar("competition_id", 36)
        .references(Competitions.id, onDelete = ReferenceOption.CASCADE)
    val updatedAt = long("updated_at").default(0L)

    override val primaryKey = PrimaryKey(runId, groupId)
}
