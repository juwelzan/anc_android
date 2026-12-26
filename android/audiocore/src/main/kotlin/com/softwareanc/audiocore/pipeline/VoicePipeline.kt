package com.softwareanc.audiocore.pipeline

import com.softwareanc.audiocore.dsp.AutomaticGainControl
import com.softwareanc.audiocore.dsp.Biquad
import com.softwareanc.audiocore.dsp.BiquadCoefficients
import com.softwareanc.audiocore.dsp.Compressor
import com.softwareanc.audiocore.dsp.Environment
import com.softwareanc.audiocore.dsp.EnvironmentAnalyzer
import com.softwareanc.audiocore.dsp.GainRamp
import com.softwareanc.audiocore.dsp.HowlGuard
import com.softwareanc.audiocore.dsp.HumFilter
import com.softwareanc.audiocore.dsp.Limiter
import com.softwareanc.audiocore.dsp.NoiseGate
import com.softwareanc.audiocore.dsp.SILENCE_DB
import com.softwareanc.audiocore.dsp.SpectralDenoiser
import com.softwareanc.audiocore.dsp.StftWindows
import com.softwareanc.audiocore.dsp.amplitudeToDb
import com.softwareanc.audiocore.dsp.dbToAmplitude
import com.softwareanc.audiocore.dsp.peakLevel
import com.softwareanc.audiocore.dsp.rootMeanSquare
import com.softwareanc.audiocore.dsp.smoothingCoefficient
import kotlin.math.abs
import kotlin.math.max

/**
 * The complete processing chain, from microphone samples to headphone samples.
 *
 * Order: input check, high-pass, hum notches, noise reduction, gate, voice equaliser, automatic
 * level, compressor, output gain, limiter, mute.
 *
 * [process] belongs to the audio thread and never allocates, locks or blocks. [config], [bypass]
 * and [muted] may be set from any thread and take effect at the next block, without a click.
 */
public class VoicePipeline(public val sampleRate: Int, initial: ProcessingConfig = ProcessingConfig()) {
    private val fftSize = fftSizeFor(sampleRate)
    private val windows = StftWindows.lowDelay(fftSize, fftSize / 8, fftSize / 4)

    /** Samples per call of [process]. */
    public val block: Int = windows.hop
    private val blocksPerSecond = sampleRate.toFloat() / block

    private val highPass = Biquad()
    private val hum = HumFilter(sampleRate).apply { prepare(block) }
    private val denoiser = SpectralDenoiser(sampleRate, windows)
    private val environment = EnvironmentAnalyzer(sampleRate, fftSize, windows.analysis.sumOf { it.toDouble() * it }.toFloat(), blocksPerSecond)
    private val gate = NoiseGate(blocksPerSecond)
    private val clarity = Array(3) { Biquad() }
    private val autoLevel = AutomaticGainControl(blocksPerSecond)
    private val compressor = Compressor(blocksPerSecond)
    private val outputGain = GainRamp()
    private val limiter = Limiter(sampleRate)
    private val howl = HowlGuard(denoiser.bins, sampleRate, fftSize, blocksPerSecond)
    private val wetGain = GainRamp()
    private val dryGain = GainRamp(0f)
    private val muteGain = GainRamp(0f)

    /** Delays the untouched signal by the processing delay, so "original" and "processed" line up. */
    private val dryDelay = FloatArray(denoiser.latencySamples + block)
    private val work = FloatArray(block)
    private val dry = FloatArray(block)

    /** Delay caused by the algorithm, on top of collecting one block. */
    public val latencySamples: Int = denoiser.latencySamples

    @Volatile
    public var config: ProcessingConfig = initial

    /** Plays the original sound for comparison. The limiter stays active. */
    @Volatile
    public var bypass: Boolean = false

    /** Silences the output while analysis continues. Used where playback could cause feedback. */
    @Volatile
    public var muted: Boolean = false

    private var applied: ProcessingConfig? = null
    private var activeHighPassHz = 0f
    private var strengthScale = 1f
    private val adaptationSmoothing = smoothingCoefficient(0.8f, blocksPerSecond)

    // Results of the latest block. Written by the audio thread and copied into telemetry by it.
    public var inputRms: Float = 0f
        private set
    public var inputPeak: Float = 0f
        private set
    public var outputRms: Float = 0f
        private set
    public var outputPeak: Float = 0f
        private set
    public var invalidSamples: Long = 0
        private set
    public var clippedSamples: Long = 0
        private set
    public val voiceProbability: Float get() = denoiser.voice.probability
    public val voiceActive: Boolean get() = denoiser.voice.isActive
    public val noiseDb: Float get() = environment.noiseDb
    public val currentEnvironment: Environment get() = environment.environment
    public val environmentConfidence: Float get() = environment.confidence
    public val mainsHz: Float get() = hum.mainsHz
    public val howlDetections: Int get() = howl.detections
    public val isHowlMuting: Boolean get() = howl.isMuting
    public val limiterReductionDb: Float get() = limiter.reductionDb
    public fun noiseReductionDb(): Float = denoiser.currentReductionDb()

    /** Input power, noise estimate and gain per FFT bin of the latest block. */
    public val spectrumPower: FloatArray get() = denoiser.power
    public val spectrumNoise: FloatArray get() = denoiser.estimator.noise
    public val spectrumGain: FloatArray get() = denoiser.gain
    public val hzPerBin: Float = sampleRate.toFloat() / fftSize
    public val spectrumScale: Float = 2f / (windows.analysis.sumOf { it.toDouble() * it }.toFloat() * fftSize)

    /** Processes [block] samples from [input] into [output]. */
    public fun process(input: FloatArray, output: FloatArray) {
        applyConfig()
        sanitize(input)
        inputRms = rootMeanSquare(work, block)
        inputPeak = peakLevel(work, block)
        delayDry()

        highPass.process(work, block)
        hum.process(work, block)
        denoiser.process(work, work)
        environment.update(denoiser.power, denoiser.estimator.noise, denoiser.voice.isActive, hum.mainsHz > 0f)
        howl.update(denoiser.power, amplitudeToDb(inputRms))
        adapt()

        val config = applied!!
        if (config.gateEnabled) gate.process(work, block, denoiser.voice.isActive)
        for (filter in clarity) filter.process(work, block)
        autoLevel.process(work, block, denoiser.voice.isActive)
        compressor.process(work, block)
        outputGain.apply(work, block, dbToAmplitude(config.outputGainDb))

        val useDry = bypass
        wetGain.apply(work, block, if (useDry) 0f else 1f)
        dryGain.apply(dry, block, if (useDry) 1f else 0f)
        for (i in 0 until block) output[i] = work[i] + dry[i]
        limiter.process(output, block)
        muteGain.apply(output, block, if (muted || howl.isMuting) 0f else 1f)
        outputRms = rootMeanSquare(output, block)
        outputPeak = peakLevel(output, block)
    }

    /** Replaces NaN and infinite samples, which would otherwise poison every filter for good. */
    private fun sanitize(input: FloatArray) {
        for (i in 0 until block) {
            val x = input[i]
            if (x.isFinite()) {
                work[i] = x
                if (abs(x) >= CLIP_LEVEL) clippedSamples++
            } else {
                work[i] = 0f
                invalidSamples++
            }
        }
    }

    private fun delayDry() {
        System.arraycopy(dryDelay, block, dryDelay, 0, dryDelay.size - block)
        System.arraycopy(work, 0, dryDelay, dryDelay.size - block, block)
        System.arraycopy(dryDelay, 0, dry, 0, block)
    }

    private fun applyConfig() {
        val next = config
        if (next === applied) return
        applied = next
        gate.thresholdDb = next.gateThresholdDb
        autoLevel.enabled = next.autoLevel
        val amount = next.voiceEnhancement
        val nyquist = sampleRate / 2f
        clarity[0].set(BiquadCoefficients.peaking(300f, 0.9f, -2.5f * amount, sampleRate))
        clarity[1].set(BiquadCoefficients.peaking(3200f.coerceAtMost(nyquist * 0.8f), 0.8f, 4.5f * amount, sampleRate))
        clarity[2].set(
            if (nyquist > 8000f) BiquadCoefficients.highShelf(7000f, 2.5f * amount, sampleRate)
            else BiquadCoefficients.IDENTITY,
        )
        compressor.ratio = 1f + 1.5f * amount
        compressor.thresholdDb = -28f
        compressor.makeupDb = 3f * amount
    }

    /** Moves strength and high-pass filter slowly towards what suits the current environment. */
    private fun adapt() {
        val config = applied!!
        var targetScale = 1f
        var targetHighPass = config.highPassHz
        if (config.adaptive) {
            when (environment.environment) {
                // Little to remove, so leave the voice alone.
                Environment.QUIET -> targetScale = 0.6f
                // Voices cannot be separated from voices; strong settings only add artefacts.
                Environment.CONVERSATION -> targetScale = 0.75f
                Environment.TRAFFIC -> targetHighPass = max(config.highPassHz, 110f)
                Environment.WIND -> targetHighPass = max(config.highPassHz, 160f)
                else -> Unit
            }
        }
        strengthScale = adaptationSmoothing * strengthScale + (1f - adaptationSmoothing) * targetScale
        denoiser.maxSuppressionDb = config.maxSuppressionDb * strengthScale

        val nextHighPass = if (activeHighPassHz == 0f) targetHighPass else
            adaptationSmoothing * activeHighPassHz + (1f - adaptationSmoothing) * targetHighPass
        // Redesigning the filter costs a few trigonometric calls, so skip changes nobody can hear.
        if (abs(nextHighPass - highPassDesignHz) > 1f) {
            highPassDesignHz = nextHighPass
            highPass.set(BiquadCoefficients.highPass(nextHighPass, BiquadCoefficients.BUTTERWORTH_Q, sampleRate))
        }
        activeHighPassHz = nextHighPass
    }

    private var highPassDesignHz = 0f

    /** Clears all signal memory, for example after the input device changed. */
    public fun reset() {
        highPass.reset()
        hum.reset()
        denoiser.reset()
        environment.reset()
        gate.reset()
        for (filter in clarity) filter.reset()
        autoLevel.reset()
        compressor.reset()
        limiter.reset()
        howl.reset()
        muteGain.reset(0f)
        dryDelay.fill(0f)
        inputRms = 0f
        outputRms = 0f
    }

    public companion object {
        private const val CLIP_LEVEL = 0.999f
        public val SUPPORTED_SAMPLE_RATES: List<Int> = listOf(48_000, 44_100, 32_000, 24_000, 16_000, 8_000)

        /** Next power of two that covers 21 ms, which resolves the harmonics of most voices. */
        public fun fftSizeFor(sampleRate: Int): Int {
            require(sampleRate in 8_000..96_000) { "Unsupported sample rate: $sampleRate Hz" }
            val wanted = (sampleRate * 0.0213f).toInt()
            var size = 128
            while (size < wanted) size *= 2
            return size
        }

        /** Level shown for silence. */
        public const val MIN_LEVEL_DB: Float = SILENCE_DB
    }
}
