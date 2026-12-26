package com.softwareanc.audiocore.engine

import kotlin.math.max
import kotlin.math.min

/**
 * Resamples by a ratio very close to one with cubic interpolation.
 *
 * Microphone and headphones run on different clocks, always over Bluetooth and often over USB. The
 * difference is tiny, but over minutes it would drain or overfill the output buffer and cause
 * clicks. Stretching the sound by a fraction of a percent absorbs it inaudibly.
 */
public class ElasticResampler {
    private var x0 = 0f
    private var x1 = 0f
    private var x2 = 0f
    private var x3 = 0f
    private var position = 0.0

    /** Output samples produced per input sample. */
    public var ratio: Double = 1.0
        set(value) {
            field = value.coerceIn(1.0 - MAX_STRETCH, 1.0 + MAX_STRETCH)
        }

    /** Writes the resampled block to [output] and returns the number of samples written. */
    public fun process(input: FloatArray, count: Int, output: FloatArray): Int {
        val step = 1.0 / ratio
        var written = 0
        for (i in 0 until count) {
            x0 = x1
            x1 = x2
            x2 = x3
            x3 = input[i]
            while (position < 1.0) {
                output[written++] = interpolate(position.toFloat())
                position += step
            }
            position -= 1.0
        }
        return written
    }

    private fun interpolate(t: Float): Float {
        if (t == 0f) return x1
        val c1 = 0.5f * (x2 - x0)
        val c2 = x0 - 2.5f * x1 + 2f * x2 - 0.5f * x3
        val c3 = 0.5f * (x3 - x0) + 1.5f * (x1 - x2)
        return ((c3 * t + c2) * t + c1) * t + x1
    }

    public fun reset() {
        x0 = 0f
        x1 = 0f
        x2 = 0f
        x3 = 0f
        position = 0.0
        ratio = 1.0
    }

    public companion object {
        /** 0.4 percent is about 7 cents, too little to notice in speech. */
        public const val MAX_STRETCH: Double = 0.004

        /** Room needed in the output array for an input block of [count] samples. */
        public fun outputCapacity(count: Int): Int = (count * (1 + MAX_STRETCH)).toInt() + 2
    }
}

/**
 * Keeps the output buffer at the smallest level that plays without gaps.
 *
 * It raises the target after an underrun and steers [ElasticResampler.ratio] so that the level
 * settles at the target.
 *
 * @param burst samples Android consumes at once.
 * @param maxTarget never buffer more than this.
 */
public class BufferController(
    private val sampleRate: Int,
    private val burst: Int,
    initialTarget: Int,
    private val maxTarget: Int,
) {
    public var target: Int = min(initialTarget, maxTarget)
        private set
    public var averageLevel: Float = target.toFloat()
        private set
    private var integral = 0.0

    /** Called once per block with the number of samples waiting in the output buffer. */
    public fun update(level: Int, blockSamples: Int): Double {
        val seconds = blockSamples.toFloat() / sampleRate
        averageLevel += (level - averageLevel) * min(seconds / LEVEL_TIME_S, 1f)
        val error = (target - averageLevel).toDouble() / sampleRate
        integral = (integral + error * seconds * INTEGRAL_GAIN).coerceIn(-MAX_CLOCK_ERROR, MAX_CLOCK_ERROR)
        return 1.0 + error * PROPORTIONAL_GAIN + integral
    }

    /** Returns true if the target could be raised. */
    public fun onUnderrun(): Boolean {
        val raised = min(target + max(burst / 2, sampleRate / 500), maxTarget)
        if (raised == target) return false
        target = raised
        return true
    }

    private companion object {
        const val LEVEL_TIME_S = 0.5f
        const val PROPORTIONAL_GAIN = 0.2
        const val INTEGRAL_GAIN = 0.01

        /** Clocks of audio devices differ by less than 0.05 percent; allow four times that. */
        const val MAX_CLOCK_ERROR = 0.002
    }
}
