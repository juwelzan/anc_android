package com.softwareanc.audiocore.dsp

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Frame-level voice activity from the statistical likelihood ratio of Sohn et al. (1999), averaged
 * over the band that carries most speech energy.
 *
 * It reports "something that stands out from the background noise in the voice band". It cannot
 * tell the user's voice from another nearby voice.
 */
public class VoiceActivityDetector(bins: Int, sampleRate: Int, fftSize: Int, framesPerSecond: Float) {
    private val firstBin = max(1, (LOW_HZ * fftSize / sampleRate).toInt())
    private val lastBin = min(bins - 1, (HIGH_HZ * fftSize / sampleRate).toInt())
    private val rise = smoothingCoefficient(RISE_S, framesPerSecond)
    private val fall = smoothingCoefficient(FALL_S, framesPerSecond)
    private val hangoverFrames = (HANGOVER_S * framesPerSecond).toInt()
    private var smoothed = 0f
    private var hangover = 0

    /** Smooth voice probability, 0 to 1. */
    public var probability: Float = 0f
        private set

    /** Decision with hysteresis and hangover, so short pauses between words do not toggle it. */
    public var isActive: Boolean = false
        private set

    public fun update(power: FloatArray, noise: FloatArray) {
        var sum = 0f
        for (k in firstBin..lastBin) {
            // Maximum-likelihood a priori SNR gives the ratio g - 1 - ln(g) for g > 1.
            val g = min(power[k] / noise[k], MAX_SNR)
            if (g > 1f) sum += g - 1f - naturalLog(g)
        }
        val ratio = min(sum / (lastBin - firstBin + 1), MAX_RATIO)
        val coefficient = if (ratio > smoothed) rise else fall
        smoothed = coefficient * smoothed + (1f - coefficient) * ratio
        probability = 1f / (1f + exp(-SLOPE * (smoothed - CENTER)))

        if (probability > ON_THRESHOLD) {
            isActive = true
            hangover = hangoverFrames
        } else if (probability < OFF_THRESHOLD) {
            if (hangover > 0) hangover-- else isActive = false
        }
    }

    public fun reset() {
        smoothed = 0f
        hangover = 0
        probability = 0f
        isActive = false
    }

    private companion object {
        const val LOW_HZ = 150f
        const val HIGH_HZ = 4000f
        const val RISE_S = 0.02f
        const val FALL_S = 0.08f
        const val HANGOVER_S = 0.15f
        const val MAX_SNR = 100f
        const val MAX_RATIO = 12f

        // Noise alone averages about 0.6 on this ratio, so the decision is centred well above it.
        const val CENTER = 1.6f
        const val SLOPE = 2.5f
        const val ON_THRESHOLD = 0.6f
        const val OFF_THRESHOLD = 0.35f
    }
}
