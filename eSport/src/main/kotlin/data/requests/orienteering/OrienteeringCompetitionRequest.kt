package com.competra.data.requests.orienteering

import com.google.gson.annotations.SerializedName

data class OrienteeringCompetitionRequest(
    @SerializedName("competitionId") val competitionId: String,
    @SerializedName("competition") val competition: CompetitionRequest,
    @SerializedName("direction") val direction: String,
    @SerializedName("punchingSystem") val punchingSystem: String,
    @SerializedName("startTimeMode") val startTimeMode: String,
    @SerializedName("countdownTimer") val countdownTimer: Long?,
    /**
     * Фактическое время старта соревнования (Unix ms). null — не менять у стартовавшего
     * соревнования (старые клиенты и веб поле не присылают) и сбросить у нестартовавшего
     * (отмена предстартового таймера возвращает соревнование в DRAFT).
     */
    @SerializedName("startTime") val startTime: Long? = null,
    @SerializedName("startIntervalSeconds") val startIntervalSeconds: Int? = null,
    /** Контрольное время соревнования в минутах; группа может переопределить его своим timeLimitMinutes. */
    @SerializedName("controlTimeMinutes") val controlTimeMinutes: Int? = null,
    /** [com.competra.domain.orienteering.OvertimePolicy]: IGNORE / DISQUALIFY / SCORE_PENALTY. */
    @SerializedName("overtimePolicy") val overtimePolicy: String? = null,
    /**
     * Политика КВ для дистанций, где места по времени (IGNORE / DISQUALIFY). null — клиент не знает
     * о формате на дистанции: тогда [overtimePolicy] обновляет политику вида формата по умолчанию.
     */
    @SerializedName("timeOvertimePolicy") val timeOvertimePolicy: String? = null,
    /** Политика КВ для дистанций с баллами (IGNORE / DISQUALIFY / SCORE_PENALTY); null — см. [timeOvertimePolicy]. */
    @SerializedName("scoreOvertimePolicy") val scoreOvertimePolicy: String? = null,
    /**
     * [com.competra.domain.orienteering.ByChoiceMode]: SCORE / MIN_CONTROLS. null — не менять
     * (старые клиенты поле не знают), для нового соревнования — SCORE.
     */
    @SerializedName("byChoiceMode") val byChoiceMode: String? = null,
    /** Командный зачёт: null — не менять, `enabled = false` — выключить. */
    @SerializedName("teamScoring") val teamScoring: TeamScoringRequest? = null,
    /**
     * Режим «Регистрация на финише». null — не менять (старые клиенты поле не знают),
     * для нового соревнования — false.
     */
    @SerializedName("isFinishRegistration") val isFinishRegistration: Boolean? = null,
    /**
     * [com.competra.domain.orienteering.DrawMode] проведённой жеребьёвки. null — не менять (старые
     * клиенты и веб, который жеребьёвку не проводит); вместе с ним сохраняются [drawCorridors] и [drawGap].
     */
    @SerializedName("drawMode") val drawMode: String? = null,
    @SerializedName("drawCorridors") val drawCorridors: Int? = null,
    @SerializedName("drawGap") val drawGap: Int? = null,
    /** [com.competra.domain.orienteering.CompetitionDiscipline]: CLASSIC / LABYRINTH. null — не менять (у нового — CLASSIC). */
    @SerializedName("discipline") val discipline: String? = null,
    /** [com.competra.domain.orienteering.RunsAggregation]: SUM. null — не менять. */
    @SerializedName("runsAggregation") val runsAggregation: String? = null,
    /**
     * [com.competra.domain.orienteering.MispunchPolicy]: DISQUALIFY / PENALTY. null — не менять
     * (у нового — DISQUALIFY); вместе с ним сохраняется [mispunchPenaltySeconds].
     */
    @SerializedName("mispunchPolicy") val mispunchPolicy: String? = null,
    /** Штраф за ошибку в секундах; учитывается только вместе с [mispunchPolicy]. */
    @SerializedName("mispunchPenaltySeconds") val mispunchPenaltySeconds: Int? = null,
    /** Переиспользование чипов. null — не менять (у нового — false). */
    @SerializedName("chipReuse") val chipReuse: Boolean? = null,
    @SerializedName("serverUpdatedAt") val serverUpdatedAt: Long? = null
)
