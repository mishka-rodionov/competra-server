package com.competra.domain.diary

import kotlin.math.roundToInt

/** Отсчёт пульса тренировки: время (Unix ms) и пульс, уд/мин. */
data class HeartRateSample(
    val timestampMs: Long,
    val bpm: Int
)

/** Средний и максимальный пульс тренировки. */
data class HeartRateAggregates(
    val avgBpm: Int,
    val maxBpm: Int
)

/**
 * Пульс тренировки одной компактной строкой (по образцу трека тренировки).
 *
 * Формат: отсчёты через `;`, поля через `:` — `tOffsetSec:bpm`, смещение в секундах от начала
 * тренировки (`startedAt`). Одинаковые подряд значения не сжимаются.
 *
 * Копии кодека — в competra-android (`domain/diary/HeartRateCodec.kt`) и competra-web-ts
 * (`src/lib/heartRate.ts`). При изменении формата править все копии.
 */
object HeartRateCodec {

    private const val SAMPLE_SEPARATOR = ";"
    private const val FIELD_SEPARATOR = ":"

    /** Допустимый пульс отсчёта — то, что вне диапазона, считается шумом датчика. */
    const val MIN_VALID_BPM = 25
    const val MAX_VALID_BPM = 240

    /** Кодирует отсчёты (в переданном порядке) относительно [startedAtMs]. */
    fun encode(startedAtMs: Long, samples: List<HeartRateSample>): String =
        samples.joinToString(SAMPLE_SEPARATOR) { sample ->
            "${(sample.timestampMs - startedAtMs) / 1000L}$FIELD_SEPARATOR${sample.bpm}"
        }

    /** Декодирует строку; битые фрагменты и пульс вне [MIN_VALID_BPM]..[MAX_VALID_BPM] пропускаются. */
    fun decode(startedAtMs: Long, encoded: String?): List<HeartRateSample> {
        if (encoded.isNullOrBlank()) return emptyList()
        return encoded.split(SAMPLE_SEPARATOR).mapNotNull { chunk ->
            val fields = chunk.split(FIELD_SEPARATOR)
            if (fields.size != 2) return@mapNotNull null
            val tOffsetSec = fields[0].trim().toLongOrNull() ?: return@mapNotNull null
            val bpm = fields[1].trim().toIntOrNull() ?: return@mapNotNull null
            if (bpm !in MIN_VALID_BPM..MAX_VALID_BPM) return@mapNotNull null
            HeartRateSample(timestampMs = startedAtMs + tOffsetSec * 1000L, bpm = bpm)
        }
    }

    /**
     * Средний (среднее арифметическое отсчётов, округление до целого) и максимальный пульс.
     * Отсчёты пишутся раз в секунду, поэтому среднее по отсчётам равно среднему по времени.
     * `null` — отсчётов нет.
     */
    fun aggregates(samples: List<HeartRateSample>): HeartRateAggregates? {
        if (samples.isEmpty()) return null
        return HeartRateAggregates(
            avgBpm = (samples.sumOf { it.bpm.toLong() }.toDouble() / samples.size).roundToInt(),
            maxBpm = samples.maxOf { it.bpm }
        )
    }
}
