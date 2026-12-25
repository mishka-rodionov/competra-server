package com.competra.data.database.entity

import org.jetbrains.exposed.v1.core.ReferenceOption
import org.jetbrains.exposed.v1.core.Table

/**
 * Временная привязка чипа к участнику (docs/specs/chip-reuse.md): кто получил чип, когда, в каком
 * заходе, когда сдал. id — клиентский UUID (выдача офлайн на Android).
 *
 * Инварианты (восстанавливаются при сохранении, см. resolveChipAssignmentConflicts): у чипа не
 * больше одной активной привязки (`released_at IS NULL`), у участника — не больше одной на заход.
 */
object ChipAssignments : Table("chip_assignments") {
    val id = varchar("id", 36)
    val competitionId = varchar("competition_id", 36)
        .references(Competitions.id, onDelete = ReferenceOption.CASCADE)
    val chipNumber = long("chip_number")
    val participantId = varchar("participant_id", 200)

    /** Заход лабиринта; null — соревнование без заходов. */
    val runId = varchar("run_id", 36).nullable()

    /** Когда выдан (Unix ms, время телефона). */
    val issuedAt = long("issued_at")

    /** [com.competra.domain.orienteering.ChipIssuedWhere]: START / FINISH / MANUAL. */
    val issuedWhere = varchar("issued_where", 20)

    /** Когда освобождён; null — чип сейчас у участника. */
    val releasedAt = long("released_at").nullable()

    /** [com.competra.domain.orienteering.ChipReleaseReason]: READ / MANUAL / REASSIGNED. */
    val releaseReason = varchar("release_reason", 20).nullable()

    /** Результат, сохранённый по этой привязке. */
    val resultId = varchar("result_id", 200).nullable()
    val isDeleted = bool("is_deleted").default(false)
    val updatedAt = long("updated_at").default(0L)

    override val primaryKey = PrimaryKey(id)

    init {
        index(false, competitionId, chipNumber)
    }
}
