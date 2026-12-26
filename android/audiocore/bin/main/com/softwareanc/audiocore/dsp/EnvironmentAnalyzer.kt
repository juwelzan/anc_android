package com.softwareanc.audiocore.dsp

import kotlin.math.max
import kotlin.math.min

/** Kinds of background sound the analyzer can name. [MIXED] means "not sure". */
public enum class Environment { MIXED, QUIET, FAN, TRAFFIC, WIND, HUM, CONVERSATION }

/**
 * Describes the background sound with a few features and names the best matching environment.
 *
 * This is a small set of hand-written fuzzy rules, not a trained classifier. It reports a
 * confidence, and it changes its answer only when a new candidate has led for a while. Its
 * measured accuracy is in docs/DSP_ALGORITHMS.md.
 *
 * @param powerScale turns summed FFT bin powers into mean square level.
 */
public class EnvironmentAnalyzer(
    sampleRate: Int,
    fftSize: Int,
    private val powerScale: Float,
    framesPerSecond: Float,
) {
    private val bins = fftSize / 2 + 1
    private val lowEnd = (200f * fftSize / sampleRate).toInt()
    private val voiceStart = (300f * fftSize / sampleRate).toInt()
    private val voiceEnd = min(bins - 1, (3400f * fftSize / sampleRate).toInt())
    private val framesPerSlice = max(1, (SLICE_S * framesPerSecond).toInt())

    // Kept as an array because iterating over `entries` would allocate on the audio thread.
    private val environments = Environment.entries.toTypedArray()
    private val scores = FloatArray(environments.size)
    private val scoreSmoothing = smoothingCoefficient(1.5f, 1f / SLICE_S)

    private val levels = SlidingValues((WINDOW_S / SLICE_S).toInt())
    private val lowLevels = SlidingValues((WINDOW_S / SLICE_S).toInt())
    private val sparsities = SlidingValues((WINDOW_S / SLICE_S).toInt())
    private var frame = 0
    private var slicePower = 0f
    private var sliceLow = 0f
    private var sliceSparsity = 0f
    private var voicedFrames = 0
    private var candidate = Environment.MIXED
    private var candidateSlices = 0

    public var environment: Environment = Environment.MIXED
        private set

    /** How well the background matches [environment], 0 to 1. */
    public var confidence: Float = 0f
        private set

    /** Background noise level in dBFS. */
    public var noiseDb: Float = SILENCE_DB
        private set

    /** Share of the noise power below 200 Hz. */
    public var lowShare: Float = 0f
        private set

    /** How much the level changes between words, in dB. */
    public var variationDb: Float = 0f
        private set

    /** The same for the part below 200 Hz. */
    public var lowVariationDb: Float = 0f
        private set

    /**
     * How unevenly power is spread over the voice band at any moment, relative to the average
     * noise spectrum. It is 0.58 for any steady or slowly swelling noise and higher for voices,
     * whose energy sits in a few harmonics.
     */
    public var sparsity: Float = 0f
        private set

    public fun update(power: FloatArray, noise: FloatArray, voiceActive: Boolean, humDetected: Boolean) {
        var total = 0f
        var low = 0f
        for (k in 1 until bins) {
            total += power[k]
            if (k <= lowEnd) low += power[k]
        }
        slicePower += total
        sliceLow += low
        if (voiceActive) voicedFrames++
        // One frame per slice is enough for this feature and keeps the logarithms affordable.
        if (frame == 0) sliceSparsity = measureSparsity(power, noise)
        if (++frame < framesPerSlice) return

        if (voicedFrames <= framesPerSlice / 2) {
            levels.add(powerToDb(slicePower * powerScale / framesPerSlice))
            lowLevels.add(powerToDb(sliceLow * powerScale / framesPerSlice))
        }
        sparsities.add(sliceSparsity)
        frame = 0
        slicePower = 0f
        sliceLow = 0f
        voicedFrames = 0

        variationDb = levels.quantile(0.8f) - levels.quantile(0.2f)
        lowVariationDb = lowLevels.quantile(0.8f) - lowLevels.quantile(0.2f)
        sparsity = sparsities.quantile(0.25f)
        measureNoise(noise)
        score(humDetected)
    }

    private fun measureSparsity(power: FloatArray, noise: FloatArray): Float {
        var sum = 0f
        var logSum = 0f
        for (k in voiceStart..voiceEnd) {
            val ratio = max(power[k] / noise[k], 1e-6f)
            sum += ratio
            logSum += naturalLog(ratio)
        }
        val count = voiceEnd - voiceStart + 1
        return naturalLog(sum / count) - logSum / count
    }

    private fun measureNoise(noise: FloatArray) {
        var total = 1e-20f
        var low = 0f
        for (k in 1 until bins) {
            total += noise[k]
            if (k <= lowEnd) low += noise[k]
        }
        lowShare = low / total
        noiseDb = powerToDb(total * powerScale)
    }

    private fun score(hum: Boolean) {
        val quiet = falling(noiseDb, -58f, -50f)
        val loud = 1f - quiet
        val voices = rising(sparsity, 0.75f, 0.95f)
        set(Environment.QUIET, quiet)
        set(Environment.HUM, if (hum) 1f else 0f)
        // Gusts of wind outrun the noise estimate and look sparse too, but lie far below any voice.
        val rumble = rising(lowShare, 0.7f, 0.85f)
        val gusts = rising(variationDb, 3.5f, 5.5f)
        set(Environment.CONVERSATION, loud * voices * (1f - rumble))
        set(Environment.WIND, loud * rumble * gusts)
        set(Environment.TRAFFIC, loud * max(1f - voices, rumble) * rising(lowShare, 0.45f, 0.6f) * (1f - rumble * gusts))
        set(Environment.FAN, loud * (1f - voices) * falling(lowShare, 0.45f, 0.6f) * falling(variationDb, 3f, 6f))
        set(Environment.MIXED, UNSURE)

        var best = Environment.MIXED
        for (e in environments) if (scores[e.ordinal] > scores[best.ordinal]) best = e
        if (best == candidate) candidateSlices++ else {
            candidate = best
            candidateSlices = 1
        }
        if (candidate != environment && candidateSlices >= SWITCH_S / SLICE_S) environment = candidate
        confidence = if (environment == Environment.MIXED) 0f else scores[environment.ordinal]
    }

    private fun set(environment: Environment, value: Float) {
        val i = environment.ordinal
        scores[i] = scoreSmoothing * scores[i] + (1f - scoreSmoothing) * value
    }

    private fun rising(x: Float, from: Float, to: Float) = ((x - from) / (to - from)).coerceIn(0f, 1f)

    private fun falling(x: Float, from: Float, to: Float) = 1f - rising(x, from, to)

    public fun reset() {
        scores.fill(0f)
        levels.clear()
        lowLevels.clear()
        sparsities.clear()
        frame = 0
        slicePower = 0f
        sliceLow = 0f
        voicedFrames = 0
        noiseDb = SILENCE_DB
        environment = Environment.MIXED
        candidate = Environment.MIXED
        candidateSlices = 0
        confidence = 0f
    }

    private companion object {
        const val SLICE_S = 0.05f
        const val WINDOW_S = 3f

        /** A name needs a better match than this. */
        const val UNSURE = 0.35f

        /** A new environment must lead for this long before it replaces the current one. */
        const val SWITCH_S = 1.5f
    }
}

/** The latest values of a feature, kept both in arrival order and sorted. Never allocates. */
internal class SlidingValues(private val capacity: Int) {
    private val values = FloatArray(capacity)
    private val sorted = FloatArray(capacity)
    private var count = 0
    private var next = 0

    fun add(value: Float) {
        if (count == capacity) removeSorted(values[next]) else count++
        values[next] = value
        next = (next + 1) % capacity
        var i = count - 1
        while (i > 0 && sorted[i - 1] > value) {
            sorted[i] = sorted[i - 1]
            i--
        }
        sorted[i] = value
    }

    /** Leaves the last of the [count] slots free. */
    private fun removeSorted(value: Float) {
        var i = 0
        while (i < count - 1 && sorted[i] != value) i++
        System.arraycopy(sorted, i + 1, sorted, i, count - 1 - i)
    }

    fun quantile(q: Float): Float = if (count == 0) 0f else sorted[(q * (count - 1)).toInt()]

    fun clear() {
        count = 0
        next = 0
    }
}
