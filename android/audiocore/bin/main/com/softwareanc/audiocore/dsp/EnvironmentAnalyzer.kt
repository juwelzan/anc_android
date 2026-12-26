package com.softwareanc.audiocore.dsp

import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Kinds of background sound the analyzer can name. [MIXED] means "not sure". */
public enum class Environment { MIXED, QUIET, FAN, TRAFFIC, WIND, HUM, CONVERSATION, SUDDEN }

/**
 * Describes the background sound with a few features and names the best matching environment.
 *
 * This is a set of hand-written fuzzy rules, not a trained classifier. It works on the noise
 * estimate and on level changes, reports a confidence, and changes its answer only when a new
 * candidate has led for a while. See docs/DSP_ALGORITHMS.md for its measured accuracy.
 */
public class EnvironmentAnalyzer(sampleRate: Int, fftSize: Int, private val windowPower: Float, private val framesPerSecond: Float) {
    private val bins = fftSize / 2 + 1
    private val hzPerBin = sampleRate.toFloat() / fftSize
    private val framesPerSlice = max(1, (SLICE_S * framesPerSecond).toInt())
    private val scores = FloatArray(Environment.entries.size)
    private val levels = FloatArray((WINDOW_S / SLICE_S).toInt())
    private val lowLevels = FloatArray(levels.size)
    private var levelCount = 0
    private var levelIndex = 0
    private var frame = 0
    private var slicePower = 0f
    private var sliceLow = 0f
    private var sliceVoice = 0f
    private var impactsPerSecond = 0f
    private var previousLevel = SILENCE_DB
    private var voiceShare = 0f
    private var candidate = Environment.MIXED
    private var candidateSlices = 0
    private val scoreSmoothing = smoothingCoefficient(1.5f, 1f / SLICE_S)

    public var environment: Environment = Environment.MIXED
        private set

    /** Confidence in [environment], 0 to 1. */
    public var confidence: Float = 0f
        private set

    /** Background noise level in dBFS. */
    public var noiseDb: Float = SILENCE_DB
        private set

    // Features, public so the benchmark can print them.
    public var lowShare: Float = 0f
        private set
    public var voiceBandShare: Float = 0f
        private set
    public var variationDb: Float = 0f
        private set
    public var lowVariationDb: Float = 0f
        private set
    public val impactRate: Float get() = impactsPerSecond
    public val voiceActivityShare: Float get() = voiceShare

    public fun update(power: FloatArray, noise: FloatArray, voiceActive: Boolean, humDetected: Boolean) {
        var total = 0f
        var low = 0f
        val lowEnd = (LOW_HZ / hzPerBin).toInt()
        for (k in 1 until bins) {
            total += power[k]
            if (k <= lowEnd) low += power[k]
        }
        slicePower += total
        sliceLow += low
        if (voiceActive) sliceVoice += 1f
        if (++frame < framesPerSlice) return

        val scale = 2f / (windowPower * (bins - 1) * 2 * framesPerSlice)
        val levelDb = powerToDb(slicePower * scale)
        val lowDb = powerToDb(sliceLow * scale)
        val voiced = sliceVoice > framesPerSlice / 2
        frame = 0
        slicePower = 0f
        sliceLow = 0f
        sliceVoice = 0f
        finishSlice(noise, levelDb, lowDb, voiced, humDetected)
    }

    private fun finishSlice(noise: FloatArray, levelDb: Float, lowDb: Float, voiced: Boolean, hum: Boolean) {
        val keep = smoothingCoefficient(WINDOW_S, 1f / SLICE_S)
        voiceShare = keep * voiceShare + (1f - keep) * (if (voiced) 1f else 0f)

        // A jump of the level that is far above the noise and starts within one slice.
        val jump = levelDb - previousLevel > IMPACT_JUMP_DB && levelDb - noiseDb > IMPACT_JUMP_DB
        impactsPerSecond = keep * impactsPerSecond + (1f - keep) * (if (jump) 1f / SLICE_S else 0f)
        previousLevel = levelDb

        levels[levelIndex] = levelDb
        lowLevels[levelIndex] = lowDb
        levelIndex = (levelIndex + 1) % levels.size
        levelCount = min(levelCount + 1, levels.size)
        variationDb = lowerHalfSpread(levels)
        lowVariationDb = lowerHalfSpread(lowLevels)

        measureSpectrum(noise)
        score(hum)
    }

    private fun measureSpectrum(noise: FloatArray) {
        var total = 1e-20f
        var low = 0f
        var voice = 0f
        for (k in 1 until bins) {
            val hz = k * hzPerBin
            total += noise[k]
            if (hz <= LOW_HZ) low += noise[k]
            if (hz in 300f..3400f) voice += noise[k]
        }
        lowShare = low / total
        voiceBandShare = voice / total
        noiseDb = powerToDb(total * 2f / (windowPower * (bins - 1) * 2))
    }

    /** Standard deviation of the levels at or below their mean, which speech peaks do not inflate. */
    private fun lowerHalfSpread(values: FloatArray): Float {
        if (levelCount < 4) return 0f
        var mean = 0f
        for (i in 0 until levelCount) mean += values[i]
        mean /= levelCount
        var sum = 0f
        var count = 0
        for (i in 0 until levelCount) if (values[i] <= mean) {
            sum += (values[i] - mean) * (values[i] - mean)
            count++
        }
        return sqrt(sum / max(count, 1))
    }

    private fun score(hum: Boolean) {
        val quiet = falling(noiseDb, -58f, -50f)
        val loud = 1f - quiet
        val steady = falling(variationDb, 2f, 5f)
        set(Environment.QUIET, quiet * falling(impactsPerSecond, 0.3f, 1f))
        set(Environment.HUM, if (hum) 1f else 0f)
        set(Environment.WIND, loud * rising(lowShare, 0.75f, 0.92f) * rising(lowVariationDb, 3f, 6f))
        set(Environment.TRAFFIC, loud * rising(lowShare, 0.45f, 0.7f) * falling(lowVariationDb, 3.5f, 6.5f))
        set(Environment.FAN, loud * falling(lowShare, 0.5f, 0.75f) * steady)
        set(Environment.CONVERSATION, loud * rising(voiceBandShare, 0.45f, 0.7f) * rising(variationDb, 2f, 4.5f))
        set(Environment.SUDDEN, rising(impactsPerSecond, 0.3f, 1f))
        set(Environment.MIXED, 0.3f)

        var best = Environment.MIXED
        for (e in Environment.entries) if (scores[e.ordinal] > scores[best.ordinal]) best = e
        if (best == candidate) candidateSlices++ else {
            candidate = best
            candidateSlices = 1
        }
        if (candidate != environment && candidateSlices >= SWITCH_S / SLICE_S) environment = candidate
        confidence = scores[environment.ordinal]
    }

    private fun set(environment: Environment, value: Float) {
        val i = environment.ordinal
        scores[i] = scoreSmoothing * scores[i] + (1f - scoreSmoothing) * value
    }

    private fun rising(x: Float, from: Float, to: Float) = ((x - from) / (to - from)).coerceIn(0f, 1f)

    private fun falling(x: Float, from: Float, to: Float) = 1f - rising(x, from, to)

    public fun reset() {
        scores.fill(0f)
        levelCount = 0
        levelIndex = 0
        frame = 0
        slicePower = 0f
        sliceLow = 0f
        sliceVoice = 0f
        impactsPerSecond = 0f
        voiceShare = 0f
        previousLevel = SILENCE_DB
        noiseDb = SILENCE_DB
        environment = Environment.MIXED
        candidate = Environment.MIXED
        candidateSlices = 0
        confidence = 0f
    }

    private companion object {
        const val SLICE_S = 0.05f
        const val WINDOW_S = 3f
        const val LOW_HZ = 200f
        const val IMPACT_JUMP_DB = 12f

        /** A new environment must lead for this long before it replaces the current one. */
        const val SWITCH_S = 2f
    }
}
