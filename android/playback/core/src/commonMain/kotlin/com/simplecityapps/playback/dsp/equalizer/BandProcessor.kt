package com.simplecityapps.playback.dsp.equalizer

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

class BandProcessor(val band: NyquistBand, val sampleRate: Int, val channelCount: Int, val referenceGain: Double) {
    private val G0 = referenceGain.fromDb()
    private val GB = band.bandwidthGain.fromDb()
    private val G1 = band.gain.fromDb()

    private val xHist = Array(channelCount) { FloatArray(2) { 0f } }
    private val yHist = Array(channelCount) { FloatArray(2) { 0f } }

    private val beta = tan((band.bandwidth / 2.0) * PI / (sampleRate / 2.0)) * (sqrt(abs((GB.pow(2)) - (G0.pow(2)))) / sqrt(abs((G1.pow(2)) - (GB.pow(2)))))

    private val a1 = -2.0 * cos(band.centerFrequency * PI / (sampleRate / 2.0)) / (1.0 + beta)
    private val a2 = (1.0 - beta) / (1.0 + beta)

    private val b0 = (G0 + (G1 * beta)) / (1.0 + beta)
    private val b1 = -2.0 * G0 * cos(band.centerFrequency * PI / (sampleRate / 2.0)) / (1.0 + beta)
    private val b2 = (G0 - (G1 * beta)) / (1.0 + beta)

    /**
     * True when [processSample] passes the signal through untouched: a flat band, whose coefficients are undefined, or one
     * centred at or above half the sample rate, which no filter at this rate can hold.
     */
    private val isBypassed = (band.bandwidthGain == 0.0 && band.gain == 0.0) || band.centerFrequency * 2 >= sampleRate

    /**
     * The biquad [processSample] runs, normalised (a0 = 1) in the order b0, b1, b2, a1, a2: what another engine (iOS's
     * `EqualizerProcessor`) needs to run this band identically. A bypassed band is the identity filter.
     */
    val coefficients: DoubleArray
        get() = if (isBypassed) doubleArrayOf(1.0, 0.0, 0.0, 0.0, 0.0) else doubleArrayOf(b0, b1, b2, a1, a2)

    init {
        if (band.gain > 0) {
            // Boost
            if (band.bandwidthGain < referenceGain || band.gain < band.bandwidthGain) {
                throw IllegalArgumentException("Invalid parameters. Boost gain ($band.gain) must be greater than bandwidth gain ($band.bandwidthGain), which must be greater than reference ($referenceGain)")
            }
        } else if (band.gain < 0) {
            // Cut
            if (band.bandwidthGain > referenceGain || band.gain > band.bandwidthGain) {
                throw IllegalArgumentException("Invalid parameters. Cut gain ($band.gain) must be less than bandwidth gain ($band.bandwidthGain), which must be less than reference ($referenceGain)")
            }
        }
    }

    /**
     * The magnitude of this band's frequency response at the normalised angular frequency [omega]
     * (radians per sample, i.e. `2 * PI * frequency / sampleRate`).
     *
     * Evaluates `|H(z)|` for the biquad `(b0 + b1.z⁻¹ + b2.z⁻²) / (1 + a1.z⁻¹ + a2.z⁻²)` at
     * `z = e^(j.omega)`, which is what [processSample] implements.
     */
    fun magnitudeAt(omega: Double): Double {
        if (isBypassed) {
            return 1.0
        }

        val cos1 = cos(omega)
        val cos2 = cos(2.0 * omega)
        val sin1 = sin(omega)
        val sin2 = sin(2.0 * omega)

        val numeratorReal = b0 + (b1 * cos1) + (b2 * cos2)
        val numeratorImaginary = -((b1 * sin1) + (b2 * sin2))
        val denominatorReal = 1.0 + (a1 * cos1) + (a2 * cos2)
        val denominatorImaginary = -((a1 * sin1) + (a2 * sin2))

        val denominator = sqrt((denominatorReal * denominatorReal) + (denominatorImaginary * denominatorImaginary))
        if (denominator == 0.0) {
            return 1.0
        }

        return sqrt((numeratorReal * numeratorReal) + (numeratorImaginary * numeratorImaginary)) / denominator
    }

    fun processSample(
        sample: Float,
        channelIndex: Int
    ): Float {
        if (isBypassed) {
            return sample
        }

        if (channelIndex >= channelCount) {
            return sample
        }

        val adjustedSample =
            (
                (b0 * sample) +
                    (b1 * xHist[channelIndex][0]) +
                    (b2 * xHist[channelIndex][1]) -
                    (a1 * yHist[channelIndex][0]) -
                    (a2 * yHist[channelIndex][1])
                ).toFloat()

        xHist[channelIndex][1] = xHist[channelIndex][0]
        xHist[channelIndex][0] = sample

        yHist[channelIndex][1] = yHist[channelIndex][0]
        yHist[channelIndex][0] = adjustedSample

        return adjustedSample
    }

    fun reset() {
        for (i in 0 until channelCount) {
            xHist[i] = FloatArray(2) { 0f }
            yHist[i] = FloatArray(2) { 0f }
        }
    }
}
