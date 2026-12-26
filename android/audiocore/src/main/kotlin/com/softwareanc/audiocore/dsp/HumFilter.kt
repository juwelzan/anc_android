package com.softwareanc.audiocore.dsp

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Finds mains hum (50 or 60 Hz and its harmonics) and removes it with narrow notch filters.
 *
 * Hum lines are only a few hertz wide, far narrower than one bin of the noise reduction FFT, so
 * the spectral stage cannot separate them from the voice around them. Detection therefore runs on
 * a decimated signal with about 1.5 Hz resolution. Nothing is filtered until hum was found in
 * several consecutive windows.
 */
public class HumFilter(private val sampleRate: Int) {
    private val decimation = max(1, (sampleRate / DECIMATED_RATE).roundToInt())
    private val decimatedRate = sampleRate.toFloat() / decimation
    private val antiAlias = Array(2) {
        Biquad(BiquadCoefficients.lowPass(ANTI_ALIAS_HZ, BiquadCoefficients.BUTTERWORTH_Q, sampleRate))
    }
    private val fft = RealFft(WINDOW)
    private val window = StftWindows.symmetric(WINDOW, WINDOW / 2).analysis
    private val history = FloatArray(WINDOW)
    private val frame = FloatArray(WINDOW)
    private val re = FloatArray(fft.bins)
    private val im = FloatArray(fft.bins)
    private var scratch = FloatArray(0)
    private var decimationPhase = 0
    private var filled = 0

    private val designs = MAINS.map { mains -> Array(HARMONICS) { notch(mains * (it + 1)) } }
    private val notches = Array(HARMONICS) { Biquad() }
    private var votes = 0
    private var candidate = NONE
    private var idleBlocks = Int.MAX_VALUE

    public var enabled: Boolean = true

    /** Detected mains frequency in Hz, or 0 when there is no hum. */
    public var mainsHz: Float = 0f
        private set

    /** Prepares work space so that [process] never allocates for blocks up to [maxBlock]. */
    public fun prepare(maxBlock: Int) {
        if (scratch.size < maxBlock) scratch = FloatArray(maxBlock)
    }

    public fun process(buffer: FloatArray, count: Int) {
        analyse(buffer, count)
        // Notches keep running for one block after release so they can glide back to neutral.
        if (mainsHz > 0f) idleBlocks = 0 else if (idleBlocks < Int.MAX_VALUE) idleBlocks++
        if (idleBlocks <= 1) for (notch in notches) notch.process(buffer, count)
    }

    private fun analyse(buffer: FloatArray, count: Int) {
        buffer.copyInto(scratch, 0, 0, count)
        for (filter in antiAlias) filter.process(scratch, count)
        while (decimationPhase < count) {
            history[filled++] = scratch[decimationPhase]
            decimationPhase += decimation
            if (filled == WINDOW) {
                decide()
                System.arraycopy(history, WINDOW / 2, history, 0, WINDOW / 2)
                filled = WINDOW / 2
            }
        }
        decimationPhase -= count
    }

    private fun decide() {
        for (i in 0 until WINDOW) frame[i] = history[i] * window[i] * window[i]
        fft.forward(frame, re, im)
        var found = NONE
        for (index in MAINS.indices) if (hasHumLines(MAINS[index])) found = index

        // Speech covers hum for seconds at a time, so a window without hum counts for much less than
        // a window with it.
        if (found != NONE && (found == candidate || votes == 0)) {
            candidate = found
            votes = minOf(votes + HIT, MAX_VOTES)
            if (votes >= VOTES_TO_ENGAGE) votes = MAX_VOTES
        } else {
            votes = max(votes - 1, 0)
        }

        if (!enabled || votes == 0) release()
        else if (votes == MAX_VOTES && mainsHz != MAINS[candidate]) engage(candidate)
    }

    /**
     * Hum needs at least three prominent lines including the third or fifth. A steady voice at 100
     * or 120 Hz has lines at the even multiples only, so it is not mistaken for hum.
     */
    private fun hasHumLines(mains: Float): Boolean {
        var lines = 0
        var oddLine = false
        for (harmonic in 1..DETECTION_HARMONICS) {
            if (prominenceDb(mains * harmonic) > PROMINENCE_DB) {
                lines++
                if (harmonic == 3 || harmonic == 5) oddLine = true
            }
        }
        return lines >= 3 && oddLine
    }

    /** Level of the strongest bin at [frequency] relative to its surroundings. */
    private fun prominenceDb(frequency: Float): Float {
        val center = (frequency * WINDOW / decimatedRate).roundToInt()
        var peak = 0f
        for (k in center - 1..center + 1) peak = max(peak, power(k))
        var sum = 0f
        for (offset in NEAR_BINS..FAR_BINS) sum += power(center - offset) + power(center + offset)
        return powerToDb(peak) - powerToDb(sum / (2 * (FAR_BINS - NEAR_BINS + 1)))
    }

    private fun power(k: Int) = re[k] * re[k] + im[k] * im[k]

    private fun engage(index: Int) {
        mainsHz = MAINS[index]
        for (i in notches.indices) notches[i].set(designs[index][i])
    }

    private fun release() {
        mainsHz = 0f
        for (notch in notches) notch.set(BiquadCoefficients.IDENTITY)
    }

    private fun notch(frequency: Float) =
        BiquadCoefficients.notch(frequency, max(frequency / NOTCH_WIDTH_HZ, 8f), sampleRate)

    public fun reset() {
        filled = 0
        votes = 0
        candidate = NONE
        decimationPhase = 0
        release()
        idleBlocks = Int.MAX_VALUE
        for (filter in antiAlias) filter.reset()
        for (notch in notches) notch.reset()
    }

    private companion object {
        val MAINS = floatArrayOf(50f, 60f)
        const val NONE = -1
        const val DECIMATED_RATE = 3000f
        const val ANTI_ALIAS_HZ = 900f
        const val WINDOW = 2048
        const val HARMONICS = 10
        const val DETECTION_HARMONICS = 7
        const val PROMINENCE_DB = 12f
        const val NEAR_BINS = 5
        const val FAR_BINS = 12
        const val NOTCH_WIDTH_HZ = 6f

        /** Three windows with hum engage the filter. It is released after eight seconds without. */
        const val HIT = 4
        const val VOTES_TO_ENGAGE = 11
        const val MAX_VOTES = 24
    }
}
