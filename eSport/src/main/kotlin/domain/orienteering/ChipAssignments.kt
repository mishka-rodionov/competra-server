package com.competra.domain.orienteering

/** Где чип привязан к участнику (docs/specs/chip-reuse.md). */
enum class ChipIssuedWhere {
    /** Выдача на старте. */
    START,

    /** Привязка при считывании на финише (разбор «неразобранного» считывания). */
    FINISH,

    /** Правка организатором. */
    MANUAL;

    companion object {
        fun fromString(raw: String?): ChipIssuedWhere = entries.firstOrNull { it.name == raw } ?: START
    }
}

/** Почему привязка закрыта. */
enum class ChipReleaseReason {
    /** Результат сохранён — чип вернулся в оборот. */
    READ,

    /** Освобождён организатором (не стартовал, сошёл, отвязан). */
    MANUAL,

    /** Чип перепривязан другому участнику. */
    REASSIGNED;

    companion object {
        fun fromStringOrNull(raw: String?): ChipReleaseReason? = entries.firstOrNull { it.name == raw }
    }
}

/** Привязка чипа — минимум полей для разбора конфликтов ([resolveChipAssignmentConflicts]). */
data class ChipAssignmentState(
    val id: String,
    val chipNumber: Long,
    val participantId: String,
    val runId: String?,
    val issuedAt: Long,
    val releasedAt: Long?,
    val releaseReason: String?
) {
    val isActive: Boolean get() = releasedAt == null
}

/**
 * Восстанавливает инварианты привязок соревнования после синхронизации с нескольких устройств:
 *
 * 1. У чипа не больше одной активной привязки: остаётся привязка с самым поздним `issuedAt`
 *    (при равенстве — с большим id), остальные закрываются `releasedAt = issuedAt` победителя,
 *    [ChipReleaseReason.REASSIGNED].
 * 2. У участника не больше одной активной привязки на заход: остаётся самая поздняя, остальные
 *    закрываются так же, но с [ChipReleaseReason.MANUAL] (её чип освобождён при новой выдаче).
 *
 * Это вариант «побеждает сервер»: клиент принимает исправленные записи при следующей синхронизации.
 *
 * @return только изменённые привязки (новые значения).
 */
fun resolveChipAssignmentConflicts(assignments: List<ChipAssignmentState>): List<ChipAssignmentState> {
    val latestFirst = compareByDescending<ChipAssignmentState> { it.issuedAt }.thenByDescending { it.id }
    val current = assignments.associateBy { it.id }.toMutableMap()
    val changed = linkedMapOf<String, ChipAssignmentState>()

    fun closeLosers(keyOf: (ChipAssignmentState) -> Any?, reason: ChipReleaseReason) {
        current.values.filter { it.isActive }.groupBy(keyOf).values
            .filter { it.size > 1 }
            .forEach { group ->
                val sorted = group.sortedWith(latestFirst)
                val winner = sorted.first()
                sorted.drop(1).forEach { loser ->
                    val closed = loser.copy(releasedAt = winner.issuedAt, releaseReason = reason.name)
                    current[loser.id] = closed
                    changed[loser.id] = closed
                }
            }
    }

    closeLosers({ it.chipNumber }, ChipReleaseReason.REASSIGNED)
    closeLosers({ it.participantId to it.runId }, ChipReleaseReason.MANUAL)
    return changed.values.toList()
}
