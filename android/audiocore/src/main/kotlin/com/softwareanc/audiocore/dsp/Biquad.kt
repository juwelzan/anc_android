package com.softwareanc.audiocore.dsp

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Normalised second-order filter coefficients, from the RBJ Audio EQ Cookbook. */
public class BiquadCoefficients private constructor(
    public val b0: Float,
    public val b1: Float,
    public val b2: Float,
    public val a1: Float,
    public val a2: Float,
) {
    /** Magnitude response in dB at [frequency]. */
    public fun responseDb(frequency: Float, sampleRate: Int): Float {
        val w = 2.0 * PI * frequency / sampleRate
        val numerator = hypot(b0 + b1 * cos(w) + b2 * cos(2 * w), b1 * sin(w) + b2 * sin(2 * w))
        val denominator = hypot(1.0 + a1 * cos(w) + a2 * cos(2 * w), a1 * sin(w) + a2 * sin(2 * w))
        return amplitudeToDb((numerator / denominator).toFloat())
    }

    public companion object {
        public const val BUTTERWORTH_Q: Float = 0.70710677f

        public val IDENTITY: BiquadCoefficients = BiquadCoefficients(1f, 0f, 0f, 0f, 0f)

        public fun highPass(frequency: Float, q: Float, sampleRate: Int): BiquadCoefficients =
            design(frequency, q, sampleRate) { c, alpha ->
                doubleArrayOf((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + alpha, -2 * c, 1 - alpha)
            }

        public fun lowPass(frequency: Float, q: Float, sampleRate: Int): BiquadCoefficients =
            design(frequency, q, sampleRate) { c, alpha ->
                doubleArrayOf((1 - c) / 2, 1 - c, (1 - c) / 2, 1 + alpha, -2 * c, 1 - alpha)
            }

        public fun notch(frequency: Float, q: Float, sampleRate: Int): BiquadCoefficients =
            design(frequency, q, sampleRate) { c, alpha ->
                doubleArrayOf(1.0, -2 * c, 1.0, 1 + alpha, -2 * c, 1 - alpha)
            }

        public fun peaking(frequency: Float, q: Float, gainDb: Float, sampleRate: Int): BiquadCoefficients {
            val a = 10.0.pow(gainDb / 40.0)
            return design(frequency, q, sampleRate) { c, alpha ->
                doubleArrayOf(1 + alpha * a, -2 * c, 1 - alpha * a, 1 + alpha / a, -2 * c, 1 - alpha / a)
            }
        }

        public fun highShelf(frequency: Float, gainDb: Float, sampleRate: Int): BiquadCoefficients {
            val a = 10.0.pow(gainDb / 40.0)
            return design(frequency, BUTTERWORTH_Q, sampleRate) { c, alpha ->
                val s = 2 * sqrt(a) * alpha
                doubleArrayOf(
                    a * ((a + 1) + (a - 1) * c + s),
                    -2 * a * ((a - 1) + (a + 1) * c),
                    a * ((a + 1) + (a - 1) * c - s),
                    (a + 1) - (a - 1) * c + s,
                    2 * ((a - 1) - (a + 1) * c),
                    (a + 1) - (a - 1) * c - s,
                )
            }
        }

        private inline fun design(
            frequency: Float,
            q: Float,
            sampleRate: Int,
            coefficients: (cosW: Double, alpha: Double) -> DoubleArray,
        ): BiquadCoefficients {
            require(frequency > 0f && frequency < sampleRate / 2f) {
                "Filter frequency $frequency Hz is outside 0 to ${sampleRate / 2} Hz"
            }
            require(q > 0f) { "Q must be positive, was $q" }
            val w = 2.0 * PI * frequency / sampleRate
            val c = coefficients(cos(w), sin(w) / (2.0 * q))
            return BiquadCoefficients(
                (c[0] / c[3]).toFloat(),
                (c[1] / c[3]).toFloat(),
                (c[2] / c[3]).toFloat(),
                (c[4] / c[3]).toFloat(),
                (c[5] / c[3]).toFloat(),
            )
        }
    }
}

/**
 * Second-order filter in transposed direct form II.
 *
 * New coefficients are reached over one block by linear interpolation, so parameter changes during
 * playback do not click.
 */
public class Biquad(initial: BiquadCoefficients = BiquadCoefficients.IDENTITY) {
    private var target = initial
    private var b0 = initial.b0
    private var b1 = initial.b1
    private var b2 = initial.b2
    private var a1 = initial.a1
    private var a2 = initial.a2
    private var z1 = 0f
    private var z2 = 0f
    private var gliding = false

    public fun set(coefficients: BiquadCoefficients) {
        if (coefficients === target) return
        target = coefficients
        gliding = true
    }

    public fun process(buffer: FloatArray, count: Int) {
        if (gliding) processGliding(buffer, count) else processSteady(buffer, count)
        // Denormal numbers slow down some CPUs by an order of magnitude.
        if (abs(z1) < DENORMAL_LIMIT) z1 = 0f
        if (abs(z2) < DENORMAL_LIMIT) z2 = 0f
    }

    private fun processSteady(buffer: FloatArray, count: Int) {
        var s1 = z1
        var s2 = z2
        for (i in 0 until count) {
            val x = buffer[i]
            val y = b0 * x + s1
            s1 = b1 * x - a1 * y + s2
            s2 = b2 * x - a2 * y
            buffer[i] = y
        }
        z1 = s1
        z2 = s2
    }

    private fun processGliding(buffer: FloatArray, count: Int) {
        val step = 1f / count
        val d0 = (target.b0 - b0) * step
        val d1 = (target.b1 - b1) * step
        val d2 = (target.b2 - b2) * step
        val e1 = (target.a1 - a1) * step
        val e2 = (target.a2 - a2) * step
        for (i in 0 until count) {
            b0 += d0
            b1 += d1
            b2 += d2
            a1 += e1
            a2 += e2
            val x = buffer[i]
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            buffer[i] = y
        }
        b0 = target.b0
        b1 = target.b1
        b2 = target.b2
        a1 = target.a1
        a2 = target.a2
        gliding = false
    }

    public fun reset() {
        z1 = 0f
        z2 = 0f
    }

    private companion object {
        const val DENORMAL_LIMIT = 1e-20f
    }
}
