package com.softwareanc.audiocore.dsp

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Tracks the noise power spectrum while speech is present.
 *
 * Implements the unbiased MMSE estimator with fixed-prior speech presence probability from
 * Gerkmann and Hendriks, "Unbiased MMSE-Based Noise Power Estimation With Low Complexity and Low
 * Tracking Delay" (IEEE TASLP, 2012). It adapts within a few hundred milliseconds and needs no
 * separate voice activity decision. The paper's per-frame constants are converted to time
 * constants here so the result does not depend on the hop size.
 *
 * @param framesPerSecond how often [update] is called.
 */
public class NoiseEstimator(
    private val bins: Int,
    framesPerSecond: Float,
    private val tuning: DenoiserTuning = DenoiserTuning(),
) {
    /** Estimated noise power per bin. */
    public val noise: FloatArray = FloatArray(bins)

    /** Probability that speech is present, per bin, from the latest frame. */
    public val speechPresence: FloatArray = FloatArray(bins)

    private val longTermPresence = FloatArray(bins)
    private val noiseSmoothing = smoothingCoefficient(tuning.noiseTime, framesPerSecond)
    private val presenceSmoothing = smoothingCoefficient(PRESENCE_TIME_S, framesPerSecond)
    private val warmUpFrames = max(1, (WARM_UP_S * framesPerSecond).toInt())
    private var framesSeen = 0

    /** Fixed a priori SNR under the hypothesis that speech is present. */
    private val priorFactor = 1f + dbToPower(tuning.presencePriorDb)
    private val exponentFactor = dbToPower(tuning.presencePriorDb) / priorFactor

    public val isWarmedUp: Boolean get() = framesSeen >= warmUpFrames

    public fun update(power: FloatArray) {
        if (framesSeen < warmUpFrames) {
            warmUp(power)
            return
        }
        for (k in 0 until bins) {
            val previous = noise[k]
            val snr = min(localAverage(power, k) / previous, MAX_EXPONENT_SNR)
            var presence = 1f / (1f + priorFactor * exp(-snr * exponentFactor))
            val longTerm = presenceSmoothing * longTermPresence[k] + (1f - presenceSmoothing) * presence
            longTermPresence[k] = longTerm
            // Without this cap, a sudden permanent rise in noise would be taken for endless speech.
            if (longTerm > STUCK_LIMIT) presence = min(presence, STUCK_LIMIT)
            speechPresence[k] = presence
            val estimate = presence * previous + (1f - presence) * power[k]
            noise[k] = max(noiseSmoothing * previous + (1f - noiseSmoothing) * estimate, MIN_NOISE)
        }
    }

    private fun localAverage(power: FloatArray, k: Int): Float {
        val spread = tuning.presenceSpread
        if (spread == 0) return power[k]
        val from = max(k - spread, 0)
        val to = min(k + spread, bins - 1)
        var sum = 0f
        for (i in from..to) sum += power[i]
        return sum / (to - from + 1)
    }

    /** Averages the first frames, which are assumed to contain mostly noise. */
    private fun warmUp(power: FloatArray) {
        framesSeen++
        val weight = 1f / framesSeen
        for (k in 0 until bins) {
            noise[k] = max(noise[k] + (power[k] - noise[k]) * weight, MIN_NOISE)
            speechPresence[k] = 0f
        }
    }

    public fun reset() {
        framesSeen = 0
        noise.fill(0f)
        speechPresence.fill(0f)
        longTermPresence.fill(0f)
    }

    private companion object {
        const val PRESENCE_TIME_S = 0.152f
        const val WARM_UP_S = 0.08f
        const val STUCK_LIMIT = 0.99f
        const val MIN_NOISE = 1e-12f
        const val MAX_EXPONENT_SNR = 80f
    }
}
