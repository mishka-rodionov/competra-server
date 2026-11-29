package com.competra.domain.diary

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HeartRateCodecTest {

    private val base = 1_790_000_000_000L

    @Test
    fun `encodes in the format shared with Android and web`() {
        val samples = listOf(
            HeartRateSample(base, 72),
            HeartRateSample(base + 1_000, 75),
            HeartRateSample(base + 61_500, 152)
        )

        val encoded = HeartRateCodec.encode(base, samples)

        assertEquals("0:72;1:75;61:152", encoded)
        assertEquals(
            listOf(HeartRateSample(base, 72), HeartRateSample(base + 1_000, 75), HeartRateSample(base + 61_000, 152)),
            HeartRateCodec.decode(base, encoded)
        )
    }

    @Test
    fun `decode skips malformed chunks and implausible values`() {
        assertEquals(
            listOf(HeartRateSample(base + 3_000, 140)),
            HeartRateCodec.decode(base, "1:2:3;x:100;2:;3:140;4:300;5:10")
        )
        assertEquals(emptyList(), HeartRateCodec.decode(base, null))
        assertEquals(emptyList(), HeartRateCodec.decode(base, ""))
    }

    @Test
    fun `aggregates are rounded mean and max`() {
        val samples = listOf(100, 101, 150).mapIndexed { i, bpm -> HeartRateSample(base + i * 1_000L, bpm) }

        assertEquals(HeartRateAggregates(avgBpm = 117, maxBpm = 150), HeartRateCodec.aggregates(samples))
        assertNull(HeartRateCodec.aggregates(emptyList()))
    }

    @Test
    fun `profile heart rate validation`() {
        assertNull(HeartRateProfile.validate(null, null))
        assertNull(HeartRateProfile.validate(190, 50))
        assertNull(HeartRateProfile.validate(190, null))
        assertNull(HeartRateProfile.validate(null, 50))
        assertEquals("ЧСС макс должна быть от 30 до 250 уд/мин", HeartRateProfile.validate(251, null))
        assertEquals("ЧСС покоя должна быть от 30 до 250 уд/мин", HeartRateProfile.validate(null, 29))
        assertEquals("ЧСС покоя должна быть меньше ЧСС макс", HeartRateProfile.validate(150, 150))
    }
}
