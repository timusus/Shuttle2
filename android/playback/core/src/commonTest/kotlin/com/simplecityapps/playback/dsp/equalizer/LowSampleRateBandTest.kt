package com.simplecityapps.playback.dsp.equalizer

import com.simplecityapps.playback.equalizer.EqualizerBandGain
import io.kotest.matchers.doubles.plusOrMinus
import io.kotest.matchers.shouldBe
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test

/** A band at or above half the sample rate has no filter: it must leave the signal, the headroom and the chart alone. */
class LowSampleRateBandTest {
    private val lowRates = listOf(8_000, 11_025, 16_000, 22_050, 32_000)
    private val lower = EqualizerBand(1_000, 3.0)
    private val top = EqualizerBand(16_000, 6.0)

    @Test
    fun theAudioComesOutAsWithoutTheBand() {
        lowRates.forEach { rate ->
            val with = run(listOf(lower, top), rate)

            with.all { abs(it) < 2f } shouldBe true
            with shouldBe run(listOf(lower), rate)
        }
    }

    @Test
    fun theBandIsHandedOverAsTheIdentityFilter() {
        lowRates.forEach { rate ->
            EqualizerCascade(listOf(top), rate).coefficients.toList() shouldBe listOf(1.0, 0.0, 0.0, 0.0, 0.0)
        }
    }

    @Test
    fun theHeadroomIgnoresTheBand() {
        lowRates.forEach { rate ->
            EqualizerCascade(listOf(lower, top), rate).headroomDb shouldBe EqualizerCascade(listOf(lower), rate).headroomDb
        }
    }

    @Test
    fun theChartIgnoresTheBand() {
        val chart = DefaultEqualizerFrequencyResponse()
        lowRates.forEach { rate ->
            val with = chart(listOf(EqualizerBandGain(1_000, 3f), EqualizerBandGain(16_000, 6f)), 0f, rate, 20f, 20_000f, 64)
            val without = chart(listOf(EqualizerBandGain(1_000, 3f)), 0f, rate, 20f, 20_000f, 64)

            with shouldBe without
        }
    }

    /** Within a tolerance: the JVM's and Apple's maths libraries round the last digits differently. */
    @Test
    fun theBandIsUnchangedAtRatesThatHoldIt() {
        val expected = mapOf(
            44_100 to listOf(1.3188173227013147, 0.8848375111112766, 0.040512739521962285, 0.8848375111112766, 0.35933006222327696),
            48_000 to listOf(1.298881795282494, 0.6996954563764025, 0.10050911747031145, 0.6996954563764025, 0.39939091275280564)
        )
        expected.forEach { (rate, coefficients) ->
            val actual = EqualizerCascade(listOf(top), rate).coefficients
            actual.size shouldBe coefficients.size
            coefficients.forEachIndexed { index, coefficient -> actual[index] shouldBe (coefficient plusOrMinus 1e-12) }
        }
    }

    /** An impulse followed by a sine, so both the ringing and the steady state are compared. */
    private fun run(bands: List<EqualizerBand>, rate: Int): List<Float> {
        val processors = bands.map { BandProcessor(it.toNyquistBand(), sampleRate = rate, channelCount = 1, referenceGain = 0.0) }
        return (0 until 4_000).map { n ->
            val input = if (n == 0) 1f else 0.5f * sin(2 * PI * 440 * n / rate).toFloat()
            processors.fold(input) { sample, processor -> processor.processSample(sample, 0) }
        }
    }
}
