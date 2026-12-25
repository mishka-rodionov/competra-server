package com.competra.domain.orienteering

/**
 * Дисциплина соревнования (docs/specs/labyrinth.md в competra-android). Решает только интерфейс и
 * пресеты клиентов: наличие заходов определяется таблицей `competition_runs`, а не дисциплиной.
 */
enum class CompetitionDiscipline {
    /** Классическое ориентирование — как до появления заходов. */
    CLASSIC,

    /** Спортивный лабиринт: заходы, переиспользование чипов, старт по станции, штраф за ошибку. */
    LABYRINTH;

    companion object {
        val DEFAULT = CLASSIC

        /** null — значение не прислано или неизвестно (клиент поле не знает). */
        fun fromStringOrNull(raw: String?): CompetitionDiscipline? = entries.firstOrNull { it.name == raw }
    }
}

/** Как из результатов зачётных заходов складывается итог. Первая версия — только сумма. */
enum class RunsAggregation {
    /** Итог — сумма (время + штраф) по зачётным заходам. */
    SUM;

    companion object {
        val DEFAULT = SUM

        fun fromStringOrNull(raw: String?): RunsAggregation? = entries.firstOrNull { it.name == raw }
    }
}

/** Что делать с ошибкой в отметке (КП дистанции не взят в правильном порядке). */
enum class MispunchPolicy {
    /** Пропуск или неверный порядок КП → снятие (DSQ), как в классике. */
    DISQUALIFY,

    /** Каждая ошибка — штраф `mispunch_penalty_seconds` секунд, статус остаётся FINISHED. */
    PENALTY;

    companion object {
        val DEFAULT = DISQUALIFY

        fun fromStringOrNull(raw: String?): MispunchPolicy? = entries.firstOrNull { it.name == raw }
    }
}
