package com.softwareanc.audiocore.dsp

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

public fun rootMeanSquare(buffer: FloatArray, count: Int): Float {
    var sum = 0f
    for (i in 0 until count) sum += buffer[i] * buffer[i]
    return sqrt(sum / count)
}

public fun peakLevel(buffer: FloatArray, count: Int): Float {
    var peak = 0f
    for (i in 0 until count) peak = max(peak, abs(buffer[i]))
    return peak
}

/** Applies a gain that moves linearly from its previous value, so level changes do not click. */
public class GainRamp(initial: Float = 1f) {
    public var current: Float = initial
        private set

    public fun apply(buffer: FloatArray, count: Int, target: Float) {
        if (current == target) {
            if (target != 1f) for (i in 0 until count) buffer[i] *= target
            return
        }
        val step = (target - current) / count
        var gain = current
        for (i in 0 until count) {
            gain += step
            buffer[i] *= gain
        }
        current = target
    }

    public fun reset(value: Float) {
        current = value
    }
}

/**
 * Downward expander that turns down what remains between words.
 *
 * It opens on level or on voice activity. Requiring both to be absent before it closes protects
 * quiet word endings.
 */
public class NoiseGate(private val blocksPerSecond: Float) {
    public var thresholdDb: Float = -60f
    public var rangeDb: Float = 12f

    private val ramp = GainRamp()
    private val attack = smoothingCoefficient(0.004f, blocksPerSecond)
    private val release = smoothingCoefficient(0.12f, blocksPerSecond)
    private var hold = 0
    private var gainDb = 0f

    public val isOpen: Boolean get() = hold > 0

    public fun process(buffer: FloatArray, count: Int, voiceActive: Boolean) {
        val level = amplitudeToDb(rootMeanSquare(buffer, count))
        if (voiceActive || level > thresholdDb) {
            hold = (HOLD_S * blocksPerSecond).toInt()
        } else if (hold > 0) {
            hold--
        }
        val target = if (hold > 0) 0f else -rangeDb
        val coefficient = if (target > gainDb) attack else release
        gainDb = coefficient * gainDb + (1f - coefficient) * target
        ramp.apply(buffer, count, dbToAmplitude(gainDb))
    }

    public fun reset() {
        hold = 0
        gainDb = 0f
        ramp.reset(1f)
    }

    private companion object {
        const val HOLD_S = 0.15f
    }
}

/** Feed-forward compressor with a soft knee. Evens out loud and quiet speech. */
public class Compressor(blocksPerSecond: Float) {
    public var thresholdDb: Float = -24f
    public var ratio: Float = 1f
    public var makeupDb: Float = 0f

    private val ramp = GainRamp()
    private val attack = smoothingCoefficient(0.008f, blocksPerSecond)
    private val release = smoothingCoefficient(0.12f, blocksPerSecond)
    private var reductionDb = 0f

    public fun process(buffer: FloatArray, count: Int) {
        val over = amplitudeToDb(rootMeanSquare(buffer, count)) - thresholdDb
        val slope = 1f - 1f / max(ratio, 1f)
        val target = when {
            over <= -KNEE_DB / 2 -> 0f
            over >= KNEE_DB / 2 -> over * slope
            else -> slope * (over + KNEE_DB / 2) * (over + KNEE_DB / 2) / (2 * KNEE_DB)
        }
        val coefficient = if (target > reductionDb) attack else release
        reductionDb = coefficient * reductionDb + (1f - coefficient) * target
        ramp.apply(buffer, count, dbToAmplitude(makeupDb - reductionDb))
    }

    public fun reset() {
        reductionDb = 0f
        ramp.reset(1f)
    }

    private companion object {
        const val KNEE_DB = 8f
    }
}

/**
 * Slow gain control that brings speech to a steady level. It only learns while voice is active, so
 * it does not pull up background noise during pauses.
 */
public class AutomaticGainControl(private val blocksPerSecond: Float) {
    public var enabled: Boolean = false

    private val ramp = GainRamp()
    private val levelSmoothing = smoothingCoefficient(0.4f, blocksPerSecond)
    private var speechPower = 0f
    private var gainDb = 0f

    public val currentGainDb: Float get() = gainDb

    public fun process(buffer: FloatArray, count: Int, voiceActive: Boolean) {
        val rms = rootMeanSquare(buffer, count)
        val power = rms * rms
        if (enabled && voiceActive && power > MIN_SPEECH_POWER) {
            speechPower = if (speechPower == 0f) power else
                levelSmoothing * speechPower + (1f - levelSmoothing) * power
            val wanted = (TARGET_DB - powerToDb(speechPower)).coerceIn(-MAX_CUT_DB, MAX_BOOST_DB)
            val step = (wanted - gainDb).coerceIn(-FALL_DB_PER_S / blocksPerSecond, RISE_DB_PER_S / blocksPerSecond)
            gainDb += step
        } else if (!enabled && gainDb != 0f) {
            val step = RISE_DB_PER_S / blocksPerSecond
            gainDb = if (gainDb > 0f) max(gainDb - step, 0f) else min(gainDb + step, 0f)
        }
        ramp.apply(buffer, count, dbToAmplitude(gainDb))
    }

    public fun reset() {
        speechPower = 0f
        gainDb = 0f
        ramp.reset(1f)
    }

    private companion object {
        const val TARGET_DB = -22f
        const val MAX_BOOST_DB = 12f
        const val MAX_CUT_DB = 12f
        const val RISE_DB_PER_S = 6f
        const val FALL_DB_PER_S = 18f
        const val MIN_SPEECH_POWER = 1e-7f
    }
}

/**
 * Peak limiter with instant attack and no lookahead, so it adds no delay. The output never exceeds
 * [ceiling]; this is the last stage before the headphones and protects hearing.
 */
public class Limiter(sampleRate: Int, public val ceiling: Float = 0.891f) {
    private val release = smoothingCoefficient(0.06f, sampleRate.toFloat())
    private var envelope = 0f

    /** Largest reduction in the latest block, in dB. */
    public var reductionDb: Float = 0f
        private set

    public fun process(buffer: FloatArray, count: Int) {
        var lowest = 1f
        for (i in 0 until count) {
            val x = buffer[i]
            envelope = max(abs(x), envelope * release)
            if (envelope > ceiling) {
                val gain = ceiling / envelope
                buffer[i] = x * gain
                lowest = min(lowest, gain)
            }
        }
        reductionDb = -amplitudeToDb(lowest)
    }

    public fun reset() {
        envelope = 0f
        reductionDb = 0f
    }
}
