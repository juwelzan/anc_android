package com.softwareanc.audiocore.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * In-place radix-2 FFT for real signals, computed through a complex FFT of half the size.
 *
 * All tables and work buffers are allocated up front, so [forward] and [inverse] never allocate.
 * An instance is not thread safe.
 */
public class RealFft(public val size: Int) {
    private val half = size / 2

    /** Number of spectrum bins, from DC to Nyquist inclusive. */
    public val bins: Int = half + 1

    private val bitReversed = IntArray(half)
    private val twiddleCos = FloatArray(half / 2)
    private val twiddleSin = FloatArray(half / 2)
    private val splitCos = FloatArray(half)
    private val splitSin = FloatArray(half)
    private val workRe = FloatArray(half)
    private val workIm = FloatArray(half)

    init {
        require(size >= 8 && size and (size - 1) == 0) { "FFT size must be a power of two >= 8, was $size" }
        val bits = Integer.numberOfTrailingZeros(half)
        for (i in 0 until half) bitReversed[i] = Integer.reverse(i) ushr (32 - bits)
        for (i in 0 until half / 2) {
            val angle = 2.0 * PI * i / half
            twiddleCos[i] = cos(angle).toFloat()
            twiddleSin[i] = sin(angle).toFloat()
        }
        for (i in 0 until half) {
            val angle = 2.0 * PI * i / size
            splitCos[i] = cos(angle).toFloat()
            splitSin[i] = sin(angle).toFloat()
        }
    }

    /** Transforms [size] samples of [input] into [bins] values of [re] and [im]. Unscaled. */
    public fun forward(input: FloatArray, re: FloatArray, im: FloatArray) {
        for (i in 0 until half) {
            val j = bitReversed[i] * 2
            workRe[i] = input[j]
            workIm[i] = input[j + 1]
        }
        butterflies()

        re[0] = workRe[0] + workIm[0]
        im[0] = 0f
        re[half] = workRe[0] - workIm[0]
        im[half] = 0f
        for (k in 1 until half) {
            val m = half - k
            val evenRe = 0.5f * (workRe[k] + workRe[m])
            val evenIm = 0.5f * (workIm[k] - workIm[m])
            val oddRe = 0.5f * (workIm[k] + workIm[m])
            val oddIm = -0.5f * (workRe[k] - workRe[m])
            val c = splitCos[k]
            val s = splitSin[k]
            re[k] = evenRe + oddRe * c + oddIm * s
            im[k] = evenIm + oddIm * c - oddRe * s
        }
    }

    /** Inverse of [forward], including the 1/N scale, so a round trip returns the input. */
    public fun inverse(re: FloatArray, im: FloatArray, output: FloatArray) {
        for (i in 0 until half) {
            val k = bitReversed[i]
            val m = half - k
            val evenRe = 0.5f * (re[k] + re[m])
            val evenIm = 0.5f * (im[k] - im[m])
            val diffRe = 0.5f * (re[k] - re[m])
            val diffIm = 0.5f * (im[k] + im[m])
            val c = splitCos[k]
            val s = splitSin[k]
            val oddRe = diffRe * c - diffIm * s
            val oddIm = diffRe * s + diffIm * c
            // Real and imaginary parts are swapped so the forward butterflies compute the inverse.
            workRe[i] = evenIm + oddRe
            workIm[i] = evenRe - oddIm
        }
        butterflies()
        val scale = 1f / half
        for (i in 0 until half) {
            output[2 * i] = workIm[i] * scale
            output[2 * i + 1] = workRe[i] * scale
        }
    }

    private fun butterflies() {
        val xr = workRe
        val xi = workIm
        var length = 2
        while (length <= half) {
            val wing = length / 2
            val stride = half / length
            var start = 0
            while (start < half) {
                var t = 0
                for (a in start until start + wing) {
                    val b = a + wing
                    val c = twiddleCos[t]
                    val s = twiddleSin[t]
                    val br = xr[b] * c + xi[b] * s
                    val bi = xi[b] * c - xr[b] * s
                    xr[b] = xr[a] - br
                    xi[b] = xi[a] - bi
                    xr[a] += br
                    xi[a] += bi
                    t += stride
                }
                start += length
            }
            length *= 2
        }
    }
}
