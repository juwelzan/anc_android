package com.softwareanc.audiocore.dsp

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * Analysis and synthesis window pair for a short-time Fourier transform.
 *
 * @property synthesisSpan number of samples at the end of the frame where [synthesis] is non-zero.
 *   This, not the FFT size, sets the delay.
 */
public class StftWindows private constructor(
    public val fftSize: Int,
    public val hop: Int,
    public val synthesisSpan: Int,
    public val analysis: FloatArray,
    public val synthesis: FloatArray,
) {
    /** Delay added on top of the time needed to collect one hop, in samples. */
    public val latencySamples: Int = synthesisSpan - hop

    init {
        normalizeOverlap()
    }

    /** Scales the synthesis window so overlapping frames sum to exactly one. */
    private fun normalizeOverlap() {
        var sum = 0.0
        for (i in 0 until fftSize) sum += analysis[i].toDouble() * synthesis[i]
        val scale = (hop / sum).toFloat()
        for (i in 0 until fftSize) synthesis[i] *= scale
    }

    public companion object {
        /** Classic square-root Hann pair. Delay grows with the FFT size. */
        public fun symmetric(fftSize: Int, hop: Int): StftWindows {
            checkSizes(fftSize, hop, fftSize)
            val window = FloatArray(fftSize) { sqrt(hann(it, fftSize)) }
            return StftWindows(fftSize, hop, fftSize, window, window.copyOf())
        }

        /**
         * Asymmetric pair after Mauler and Martin (2007). The analysis window spans the whole
         * frame, which keeps the frequency resolution, while the synthesis window only covers the
         * last [synthesisSpan] samples, which keeps the delay short.
         */
        public fun lowDelay(fftSize: Int, hop: Int, synthesisSpan: Int): StftWindows {
            checkSizes(fftSize, hop, synthesisSpan)
            require(synthesisSpan < fftSize) { "A low-delay synthesis span must be shorter than the FFT" }
            val tail = synthesisSpan / 2
            val rise = fftSize - tail
            val spanStart = fftSize - synthesisSpan
            val analysis = FloatArray(fftSize) {
                if (it < rise) sqrt(hann(it, 2 * rise)) else sqrt(hann(it - spanStart, synthesisSpan))
            }
            val synthesis = FloatArray(fftSize) {
                when {
                    it < spanStart -> 0f
                    it < rise -> hann(it - spanStart, synthesisSpan) / analysis[it]
                    else -> analysis[it]
                }
            }
            return StftWindows(fftSize, hop, synthesisSpan, analysis, synthesis)
        }

        private fun checkSizes(fftSize: Int, hop: Int, span: Int) {
            require(hop > 0 && span % hop == 0 && span / hop >= 2) {
                "The synthesis span ($span) must be at least two whole hops ($hop)"
            }
            require(fftSize % 2 == 0 && span <= fftSize) { "Invalid FFT size $fftSize" }
        }

        private fun hann(n: Int, length: Int): Float = (0.5 * (1.0 - cos(2.0 * PI * n / length))).toFloat()
    }
}

/** Modifies one spectrum in place. */
public fun interface SpectrumProcessor {
    public fun process(re: FloatArray, im: FloatArray)
}

/** Streaming STFT analysis and overlap-add synthesis, one hop at a time, without allocation. */
public class Stft(public val windows: StftWindows) {
    private val fftSize = windows.fftSize
    private val hop = windows.hop
    private val fft = RealFft(fftSize)
    private val history = FloatArray(fftSize)
    private val frame = FloatArray(fftSize)
    private val overlap = FloatArray(windows.synthesisSpan)
    private val spanStart = fftSize - windows.synthesisSpan
    private val re = FloatArray(fft.bins)
    private val im = FloatArray(fft.bins)

    public val bins: Int = fft.bins

    /** Reads one hop from [input] and writes one hop to [output]. They may be the same array. */
    public fun process(input: FloatArray, output: FloatArray, processor: SpectrumProcessor) {
        System.arraycopy(history, hop, history, 0, fftSize - hop)
        System.arraycopy(input, 0, history, fftSize - hop, hop)
        val analysis = windows.analysis
        for (i in 0 until fftSize) frame[i] = history[i] * analysis[i]

        fft.forward(frame, re, im)
        processor.process(re, im)
        fft.inverse(re, im, frame)

        val synthesis = windows.synthesis
        for (i in overlap.indices) overlap[i] += frame[spanStart + i] * synthesis[spanStart + i]
        System.arraycopy(overlap, 0, output, 0, hop)
        System.arraycopy(overlap, hop, overlap, 0, overlap.size - hop)
        overlap.fill(0f, overlap.size - hop, overlap.size)
    }

    public fun reset() {
        history.fill(0f)
        overlap.fill(0f)
    }
}
