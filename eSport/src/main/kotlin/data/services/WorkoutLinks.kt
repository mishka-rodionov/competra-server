package com.competra.data.services

import com.competra.data.database.entity.diary.WorkoutSourceLinks
import org.jetbrains.exposed.v1.core.and
import org.jetbrains.exposed.v1.core.eq
import org.jetbrains.exposed.v1.core.inList
import org.jetbrains.exposed.v1.jdbc.deleteWhere
import org.jetbrains.exposed.v1.jdbc.insert
import org.jetbrains.exposed.v1.jdbc.select
import org.jetbrains.exposed.v1.jdbc.selectAll

/** Внешний id тренировки у источника (`workout_source_links`): `COMPETITION` → id участника, `HEALTH_CONNECT` → `metadata.id`. */
data class SourceLink(val source: String, val externalId: String)

/**
 * Работа со связями тренировки с внешними id (`watch-sync.md`, разделы 6 и 10.1). Вызывается внутри открытой
 * транзакции. Ключ `(user_id, source, external_id)` — одна тренировка на внешний id: привязка id к другой тренировке
 * переносит связь.
 */
internal object WorkoutLinks {

    /** Длина `workout_source_links.external_id`. */
    const val MAX_EXTERNAL_ID = 100

    /** Тренировка пользователя, связанная с внешним id; `null` — такой связи нет. */
    fun linkedWorkoutId(userId: String, source: String, externalId: String): Long? =
        WorkoutSourceLinks.select(WorkoutSourceLinks.workoutId)
            .where {
                (WorkoutSourceLinks.userId eq userId) and (WorkoutSourceLinks.linkSource eq source) and
                    (WorkoutSourceLinks.externalId eq externalId)
            }
            .singleOrNull()
            ?.get(WorkoutSourceLinks.workoutId)

    /** Первая из [links], уже связанная с тренировкой пользователя, — id этой тренировки. */
    fun firstLinkedWorkoutId(userId: String, links: List<SourceLink>): Long? =
        links.firstNotNullOfOrNull { linkedWorkoutId(userId, it.source, it.externalId) }

    /** Связывает внешний id с тренировкой [workoutId]; был связан с другой — связь переносится. */
    fun attach(workoutId: Long, userId: String, source: String, externalId: String, now: Long) {
        val current = linkedWorkoutId(userId, source, externalId)
        if (current == workoutId) return
        if (current != null) {
            @Suppress("DEPRECATION")
            WorkoutSourceLinks.deleteWhere {
                (WorkoutSourceLinks.userId eq userId) and (WorkoutSourceLinks.linkSource eq source) and
                    (WorkoutSourceLinks.externalId eq externalId)
            }
        }
        WorkoutSourceLinks.insert {
            it[WorkoutSourceLinks.workoutId] = workoutId
            it[WorkoutSourceLinks.userId] = userId
            it[WorkoutSourceLinks.linkSource] = source
            it[WorkoutSourceLinks.externalId] = externalId
            it[createdAt] = now
        }
    }

    /**
     * Связи тренировки из источников [sources] становятся ровно [links]: лишние удаляются, новые добавляются (чужие
     * тренировки их теряют). Связи других источников (тренировка-старт, облака) не трогаются.
     */
    fun replace(workoutId: Long, userId: String, sources: Set<String>, links: List<SourceLink>, now: Long) {
        val keep = links.filter { it.source in sources }.toSet()
        @Suppress("DEPRECATION")
        WorkoutSourceLinks.deleteWhere { (WorkoutSourceLinks.workoutId eq workoutId) and (WorkoutSourceLinks.linkSource inList sources) }
        keep.forEach { attach(workoutId, userId, it.source, it.externalId, now) }
    }

    /** Связи тренировок по порядку источника и id. */
    fun linksOf(workoutIds: Collection<Long>): Map<Long, List<SourceLink>> {
        if (workoutIds.isEmpty()) return emptyMap()
        return WorkoutSourceLinks.selectAll()
            .where { WorkoutSourceLinks.workoutId inList workoutIds }
            .map { it[WorkoutSourceLinks.workoutId] to SourceLink(it[WorkoutSourceLinks.linkSource], it[WorkoutSourceLinks.externalId]) }
            .groupBy({ it.first }, { it.second })
            .mapValues { (_, list) -> list.sortedWith(compareBy({ it.source }, { it.externalId })) }
    }

    /** Тренировки, связанные с внешними id одного источника. */
    fun workoutIdsFor(source: String, externalIds: Collection<String>): List<Long> {
        if (externalIds.isEmpty()) return emptyList()
        return WorkoutSourceLinks.select(WorkoutSourceLinks.workoutId)
            .where { (WorkoutSourceLinks.linkSource eq source) and (WorkoutSourceLinks.externalId inList externalIds) }
            .map { it[WorkoutSourceLinks.workoutId] }
    }

    /** Внешний id источника [source] у тренировки; `null` — связи нет. */
    fun externalIdOf(workoutId: Long, source: String): String? =
        WorkoutSourceLinks.select(WorkoutSourceLinks.externalId)
            .where { (WorkoutSourceLinks.workoutId eq workoutId) and (WorkoutSourceLinks.linkSource eq source) }
            .firstOrNull()
            ?.get(WorkoutSourceLinks.externalId)
}
