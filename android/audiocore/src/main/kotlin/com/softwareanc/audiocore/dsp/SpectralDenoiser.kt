package com.softwareanc.audiocore.dsp

import kotlin.math.max
import kotlin.math.min

/**
 * Single-channel noise reduction in the short-time spectral domain.
 *
 * Combines [Stft], [NoiseEstimator], [VoiceActivityDetector] and a [GainRule]. Spectra are kept in
 * public read-only arrays so the user interface can draw what the algorithm actually sees.
 */
public class SpectralDenoiser(
    sampleRate: Int,
    windows: StftWindows,
    private val tuning: DenoiserTuning = DenoiserTuning(),
    ruleFactory: (bins: Int, framesPerSecond: Float, tuning: DenoiserTuning) -> GainRule = ::LogMmseGain,
) {
    private val stft = Stft(windows)
    private val framesPerSecond = sampleRate.toFloat() / windows.hop
    private val rule = ruleFactory(stft.bins, framesPerSecond, tuning)
    private val rawGain = FloatArray(stft.bins)
    private val processor = SpectrumProcessor(::processSpectrum)

    public val bins: Int = stft.bins
    public val hop: Int = windows.hop
    public val latencySamples: Int = windows.latencySamples

    public val estimator: NoiseEstimator = NoiseEstimator(bins, framesPerSecond, tuning)
    public val voice: VoiceActivityDetector =
        VoiceActivityDetector(bins, sampleRate, windows.fftSize, framesPerSecond)

    /** Noisy input power per bin for the latest frame. */
    public val power: FloatArray = FloatArray(bins)

    /** Gain applied per bin in the latest frame. */
    public val gain: FloatArray = FloatArray(bins)

    /** Largest attenuation applied to a bin, in dB. Zero passes audio through, only delayed. */
    public var maxSuppressionDb: Float = 0f
        set(value) {
            field = value
            pauseFloor = suppressionFloor(value)
            speechFloor = suppressionFloor(max(value - tuning.speechReliefDb, 0f))
        }

    private var pauseFloor = 1f
    private var speechFloor = 1f
    private var floor = 1f
    private val floorSmoothing = smoothingCoefficient(0.05f, framesPerSecond)

    public fun process(input: FloatArray, output: FloatArray) {
        stft.process(input, output, processor)
    }

    private fun processSpectrum(re: FloatArray, im: FloatArray) {
        for (k in 0 until bins) power[k] = re[k] * re[k] + im[k] * im[k]
        estimator.update(power)
        voice.update(power, estimator.noise)

        // The floor glides, so changing the strength while audio runs causes no click.
        val targetFloor = pauseFloor + (speechFloor - pauseFloor) * voice.probability
        floor = floorSmoothing * floor + (1f - floorSmoothing) * targetFloor
        if (!estimator.isWarmedUp) {
            rawGain.fill(1f)
        } else {
            rule.compute(power, estimator.noise, estimator.speechPresence, min(floor, 1f), rawGain)
        }

        // Light smoothing across frequency shortens the filter's impulse response. This limits the
        // time aliasing that the short synthesis window would otherwise let through.
        val last = bins - 1
        gain[0] = rawGain[0]
        gain[last] = rawGain[last]
        for (k in 1 until last) gain[k] = 0.25f * rawGain[k - 1] + 0.5f * rawGain[k] + 0.25f * rawGain[k + 1]
        for (k in 0 until bins) {
            re[k] *= gain[k]
            im[k] *= gain[k]
        }
    }

    /** Average attenuation in dB over the whole spectrum, weighted by input power. */
    public fun currentReductionDb(): Float {
        var before = 0f
        var after = 0f
        for (k in 0 until bins) {
            before += power[k]
            after += power[k] * gain[k] * gain[k]
        }
        return if (before <= 0f) 0f else max(powerToDb(before) - powerToDb(max(after, 1e-12f)), 0f)
    }

    public fun reset() {
        stft.reset()
        rule.reset()
        estimator.reset()
        voice.reset()
        floor = 1f
    }
}
