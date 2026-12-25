package com.competra.data.database.entity

import org.jetbrains.exposed.v1.core.Table

/**
 * Расширение ядра [Competitions] специфичными для ориентирования полями.
 *
 * Идентичность 1:1: [id] совпадает с [Competitions.id] (один и тот же клиентский UUID),
 * одновременно является первичным ключом и внешним ключом на ядро (CASCADE при удалении).
 * Отдельной колонки competition_id больше нет, владелец (ownerId) переехал в [Competitions].
 */
object OrienteeringCompetitions : Table("orienteering_competitions") {
    val id = varchar("id", 36).references(Competitions.id, onDelete = org.jetbrains.exposed.v1.core.ReferenceOption.CASCADE)
    val direction = varchar("direction", 100)
    val punchingSystem = varchar("punching_system", 100)
    val startTimeMode = varchar("start_time_mode", 100)
    val countdownTimer = long("countdown_timer").nullable()
    val startTime = long("start_time").nullable()
    val startIntervalSeconds = integer("start_interval_seconds").nullable()

    /**
     * Контрольное время соревнования в минутах (null — не задано).
     * Группа может переопределить его через [ParticipantGroups.timeLimitMinutes].
     */
    val controlTimeMinutes = integer("control_time_minutes").nullable()

    /**
     * [com.competra.domain.orienteering.OvertimePolicy] — что делать с превысившими КВ на дистанциях
     * формата по умолчанию (legacy-поле для клиентов без формата на дистанции; всегда равно
     * [timeOvertimePolicy] или [scoreOvertimePolicy] — см. OvertimePolicies.legacy).
     */
    val overtimePolicy = varchar("overtime_policy", 20).default("IGNORE")

    /** Политика КВ для дистанций, где места по времени; null — соревнование до фичи (см. OvertimePolicies.resolve). */
    val timeOvertimePolicy = varchar("time_overtime_policy", 20).nullable()

    /** Политика КВ для дистанций с баллами (score-О); null — соревнование до фичи. */
    val scoreOvertimePolicy = varchar("score_overtime_policy", 20).nullable()

    /** [com.competra.domain.orienteering.ByChoiceMode] — итог формата «по выбору»: по баллам или по минимуму КП. */
    val byChoiceMode = varchar("by_choice_mode", 20).default("SCORE")

    /** Настройки командного зачёта JSON-ом ([com.competra.domain.orienteering.TeamScoring]); null — зачёта нет. */
    val teamScoring = text("team_scoring").nullable()

    /**
     * Режим «Регистрация на финише»: участники заводятся организатором при считывании незнакомого
     * чипа на финише (Android). Задаётся при создании соревнования.
     */
    val isFinishRegistration = bool("is_finish_registration").default(false)

    /** [com.competra.domain.orienteering.DrawMode] проведённой жеребьёвки; null — не проводилась. */
    val drawMode = varchar("draw_mode", 20).nullable()

    /** Число коридоров жеребьёвки по дистанциям (только для DISTANCE). */
    val drawCorridors = integer("draw_corridors").nullable()

    /** Минимальный зазор между стартами одной дистанции в интервалах (только для DISTANCE). */
    val drawGap = integer("draw_gap").nullable()

    /**
     * [com.competra.domain.orienteering.CompetitionDiscipline]: CLASSIC / LABYRINTH. Решает только
     * интерфейс и пресеты; наличие заходов — по таблице [CompetitionRuns].
     */
    val discipline = varchar("discipline", 20).default("CLASSIC")

    /** [com.competra.domain.orienteering.RunsAggregation] — как складывается итог по заходам (SUM). */
    val runsAggregation = varchar("runs_aggregation", 20).default("SUM")

    /** [com.competra.domain.orienteering.MispunchPolicy]: DISQUALIFY / PENALTY — что делать с ошибкой в отметке. */
    val mispunchPolicy = varchar("mispunch_policy", 20).default("DISQUALIFY")

    /** Штраф в секундах за каждую ошибку при [mispunchPolicy] = PENALTY; null — не задан. */
    val mispunchPenaltySeconds = integer("mispunch_penalty_seconds").nullable()

    /**
     * Переиспользование чипов (docs/specs/chip-reuse.md): чип привязывается к участнику временно
     * ([ChipAssignments]) и освобождается при сохранении результата.
     */
    val chipReuse = bool("chip_reuse").default(false)

    val updatedAt = long("updated_at").default(0L)

    override val primaryKey = PrimaryKey(id)
}
