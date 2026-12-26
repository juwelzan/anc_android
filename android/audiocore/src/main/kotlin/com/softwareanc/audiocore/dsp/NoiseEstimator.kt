package com.softwareanc.audiocore.dsp

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * Tracks the noise power spectrum while speech is present.
 *
 * The estimate itself follows Gerkmann and Hendriks, "Unbiased MMSE-Based Noise Power Estimation
 * With Low Complexity and Low Tracking Delay" (IEEE TASLP, 2012), with a longer memory because
 * that measurably preserved more speech. The longer memory alone would react far too slowly when
 * noise suddenly rises, for example when a fan is switched on. A minimum tracker in the spirit of
 * Martin (2001) covers that case: power that stays high in a bin for longer than any speech sound
 * lasts must be noise. The same minimum also limits the estimate from above, so it falls at once
 * when noise stops or when the engine was started in the middle of a sentence.
 *
 * @param framesPerSecond how often [update] is called.
 */
public class NoiseEstimator(
    private val bins: Int,
    framesPerSecond: Float,
    tuning: DenoiserTuning = DenoiserTuning(),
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

    private val presenceFactor = 1f + dbToPower(tuning.presencePriorDb)
    private val presenceExponent = dbToPower(tuning.presencePriorDb) / presenceFactor

    private val noiseFactor = 1f + dbToPower(tuning.noisePriorDb)
    private val noiseExponent = dbToPower(tuning.noisePriorDb) / noiseFactor

    private val shortTermPower = FloatArray(bins)
    private val shortTermSmoothing = smoothingCoefficient(tuning.minimumSmoothing, framesPerSecond)
    private val segmentFrames = max(1, (tuning.minimumWindow / SEGMENTS * framesPerSecond).toInt())
    private val segmentMinimum = Array(SEGMENTS) { FloatArray(bins) }
    private val runningMinimum = FloatArray(bins)
    private val pastMinimum = FloatArray(bins)
    private val minOverMinimum = tuning.minOverMinimum
    private val maxOverMinimum = tuning.maxOverMinimum
    private var segment = 0
    private var segmentsSeen = 0
    private var segmentPosition = 0

    init {
        reset()
    }

    public val isWarmedUp: Boolean get() = framesSeen >= warmUpFrames

    public fun update(power: FloatArray) {
        if (framesSeen < warmUpFrames) {
            warmUp(power)
            return
        }
        for (k in 0 until bins) {
            val previous = noise[k]
            val snr = min(power[k] / previous, MAX_EXPONENT_SNR)
            speechPresence[k] = 1f / (1f + presenceFactor * exp(-snr * presenceExponent))

            var presence = 1f / (1f + noiseFactor * exp(-snr * noiseExponent))
            val longTerm = presenceSmoothing * longTermPresence[k] + (1f - presenceSmoothing) * presence
            longTermPresence[k] = longTerm
            if (longTerm > STUCK_LIMIT) presence = min(presence, STUCK_LIMIT)
            val estimate = presence * previous + (1f - presence) * power[k]
            val tracked = noiseSmoothing * previous + (1f - noiseSmoothing) * estimate

            shortTermPower[k] = shortTermSmoothing * shortTermPower[k] + (1f - shortTermSmoothing) * power[k]
            runningMinimum[k] = min(runningMinimum[k], shortTermPower[k])
            val minimum = min(runningMinimum[k], pastMinimum[k])
            val lowerBound = if (segmentsSeen >= SEGMENTS) minimum * minOverMinimum else 0f
            noise[k] = max(min(max(tracked, lowerBound), minimum * maxOverMinimum), MIN_NOISE)
        }
        if (++segmentPosition == segmentFrames) startSegment()
    }

    /** Keeps the minima of the last few segments, so old ones expire without storing every frame. */
    private fun startSegment() {
        segmentPosition = 0
        runningMinimum.copyInto(segmentMinimum[segment])
        segment = (segment + 1) % SEGMENTS
        segmentsSeen++
        runningMinimum.fill(Float.MAX_VALUE)
        pastMinimum.fill(Float.MAX_VALUE)
        for (minima in segmentMinimum) {
            for (k in 0 until bins) pastMinimum[k] = min(pastMinimum[k], minima[k])
        }
    }

    /** Averages the first frames, which are assumed to contain mostly noise. */
    private fun warmUp(power: FloatArray) {
        framesSeen++
        val weight = 1f / framesSeen
        for (k in 0 until bins) {
            noise[k] = max(noise[k] + (power[k] - noise[k]) * weight, MIN_NOISE)
            shortTermPower[k] = noise[k]
        }
    }

    public fun reset() {
        framesSeen = 0
        noise.fill(0f)
        speechPresence.fill(0f)
        longTermPresence.fill(0f)
        shortTermPower.fill(0f)
        for (minima in segmentMinimum) minima.fill(Float.MAX_VALUE)
        pastMinimum.fill(Float.MAX_VALUE)
        runningMinimum.fill(Float.MAX_VALUE)
        segment = 0
        segmentsSeen = 0
        segmentPosition = 0
    }

    private companion object {
        const val PRESENCE_TIME_S = 0.152f
        const val WARM_UP_S = 0.08f
        const val STUCK_LIMIT = 0.99f
        const val MIN_NOISE = 1e-12f
        const val MAX_EXPONENT_SNR = 80f

        const val SEGMENTS = 4
    }
}
