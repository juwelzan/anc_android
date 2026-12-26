package com.softwareanc.audiocore.dsp

import kotlin.math.abs
import kotlin.math.max

/**
 * Detects acoustic feedback and tells the pipeline to mute for a moment.
 *
 * Routes that play through the phone speaker are never monitored, but Android cannot tell a
 * Bluetooth loudspeaker from Bluetooth headphones, so a second safeguard is needed. Two signs count
 * as feedback: a single frequency that dominates the spectrum, stays in place and is loud or
 * growing (only its own level counts, so speech that starts over a steady hum is not mistaken for
 * feedback); or a limiter that has been working hard without a break, which no voice causes.
 */
public class HowlGuard(
    private val bins: Int,
    sampleRate: Int,
    fftSize: Int,
    private val framesPerSecond: Float,
    private val powerScale: Float,
) {
    private val firstBin = (250f * fftSize / sampleRate).toInt()
    private val history = FloatArray((HISTORY_S * framesPerSecond).toInt().coerceAtLeast(2))
    private var historyIndex = 0
    private var peakBin = 0
    private var steadyFrames = 0
    private var overloadFrames = 0
    private var muteFrames = 0

    /** True while the output should be muted. */
    public val isMuting: Boolean get() = muteFrames > 0

    /** Number of times feedback was detected since the last reset. */
    public var detections: Int = 0
        private set

    /**
     * @param power input power per bin.
     * @param limiterDb how much the output limiter reduced the previous block.
     */
    public fun update(power: FloatArray, limiterDb: Float) {
        if (muteFrames > 0) {
            muteFrames--
            return
        }
        overloadFrames = if (limiterDb > OVERLOAD_DB) overloadFrames + 1 else 0
        var best = firstBin
        var total = 0f
        for (k in firstBin until bins) {
            total += power[k]
            if (power[k] > power[best]) best = k
        }
        var peak = 0f
        for (k in max(best - 2, 0)..minOf(best + 2, bins - 1)) peak += power[k]
        val dominant = total > 0f && peak > DOMINANCE * total

        steadyFrames = if (dominant && abs(best - peakBin) <= 1) steadyFrames + 1 else 0
        peakBin = best
        val levelDb = powerToDb(peak * powerScale)
        val earlier = history[historyIndex]
        history[historyIndex] = levelDb
        historyIndex = (historyIndex + 1) % history.size

        val threatening = levelDb > LOUD_DB || (levelDb > AUDIBLE_DB && levelDb - earlier > GROWTH_DB)
        val tonal = steadyFrames > STEADY_S * framesPerSecond && threatening
        if (tonal || overloadFrames > OVERLOAD_S * framesPerSecond) {
            muteFrames = (MUTE_S * framesPerSecond).toInt()
            steadyFrames = 0
            overloadFrames = 0
            detections++
        }
    }

    public fun reset() {
        // Nothing counts as growth until there is a real history to compare with.
        history.fill(Float.MAX_VALUE)
        steadyFrames = 0
        overloadFrames = 0
        muteFrames = 0
        detections = 0
    }

    init {
        reset()
    }

    private companion object {
        const val HISTORY_S = 0.4f
        const val STEADY_S = 0.25f
        const val MUTE_S = 1.5f
        const val DOMINANCE = 0.97f
        const val LOUD_DB = -20f
        const val AUDIBLE_DB = -45f
        const val GROWTH_DB = 8f
        const val OVERLOAD_DB = 2f
        const val OVERLOAD_S = 0.5f
    }
}
