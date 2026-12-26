package com.softwareanc.audiocore.pipeline

import com.softwareanc.audiocore.dsp.Environment
import com.softwareanc.audiocore.dsp.amplitudeToDb
import com.softwareanc.audiocore.dsp.powerToDb
import com.softwareanc.audiocore.engine.TimingStats
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/** One picture of what the pipeline is doing. All levels are in dB relative to full scale. */
public class TelemetryFrame internal constructor() {
    public var sequence: Long = 0
        internal set
    public var inputDb: Float = VoicePipeline.MIN_LEVEL_DB
        internal set
    public var inputPeakDb: Float = VoicePipeline.MIN_LEVEL_DB
        internal set
    public var outputDb: Float = VoicePipeline.MIN_LEVEL_DB
        internal set
    public var noiseDb: Float = VoicePipeline.MIN_LEVEL_DB
        internal set
    public var reductionDb: Float = 0f
        internal set
    public var voiceProbability: Float = 0f
        internal set
    public var voiceActive: Boolean = false
        internal set
    public var environment: Environment = Environment.MIXED
        internal set
    public var environmentConfidence: Float = 0f
        internal set
    public var mainsHz: Float = 0f
        internal set
    public var howlMuting: Boolean = false
        internal set
    public var howlDetections: Int = 0
        internal set
    public var clippedSamples: Long = 0
        internal set
    public var invalidSamples: Long = 0
        internal set

    /** Level per frequency band of the input, the estimated noise and the result. */
    public val inputBands: FloatArray = FloatArray(BANDS)
    public val noiseBands: FloatArray = FloatArray(BANDS)
    public val outputBands: FloatArray = FloatArray(BANDS)

    /** Loudest sample, 0 to 1, in each of [WAVE_POINTS] equal parts of the time since the last frame. */
    public val inputWave: FloatArray = FloatArray(WAVE_POINTS)
    public val outputWave: FloatArray = FloatArray(WAVE_POINTS)

    /** Input and output positions at the same moment, for the latency calculation. */
    public var framesRead: Long = 0
        internal set
    public var framesWritten: Long = 0
        internal set

    /** Time to process one block, measured over about one second. */
    public var processingMeanMicros: Float = 0f
        internal set
    public var processingP99Micros: Float = 0f
        internal set
    public var processingMaxMicros: Float = 0f
        internal set

    public companion object {
        public const val BANDS: Int = 32
        public const val WAVE_POINTS: Int = 4
    }
}

/**
 * Hands measurements from the audio thread to the user interface.
 *
 * Three frames take turns: one being written, one finished, one being read. Neither side ever
 * waits for the other, and nothing is allocated.
 */
public class Telemetry(private val pipeline: VoicePipeline, framesPerSecond: Int = 20) {
    private var writing = TelemetryFrame()
    private val finished = AtomicReference(TelemetryFrame())
    private var reading = TelemetryFrame()
    private val blocksPerPoint =
        max(1, (pipeline.sampleRate.toFloat() / pipeline.block / framesPerSecond / TelemetryFrame.WAVE_POINTS).roundToInt())
    private val blocksPerSecond = pipeline.sampleRate / pipeline.block
    private val timing = TimingStats()
    private var meanMicros = 0f
    private var p99Micros = 0f
    private var maxMicros = 0f
    private var blocks = 0
    private var point = 0
    private var inputPeak = 0f
    private var outputPeak = 0f
    private var framePeak = 0f
    private var sequence = 0L
    private val firstBin = IntArray(TelemetryFrame.BANDS + 1)

    init {
        val top = minOf(HIGHEST_HZ, pipeline.sampleRate / 2f)
        val last = pipeline.spectrumPower.size - 1
        for (i in 0..TelemetryFrame.BANDS) {
            val hz = LOWEST_HZ * (top / LOWEST_HZ).pow(i.toFloat() / TelemetryFrame.BANDS)
            val bin = (hz / pipeline.hzPerBin).roundToInt()
            // Low bands are narrower than one bin; each still gets a bin of its own.
            firstBin[i] = (if (i == 0) bin.coerceAtLeast(1) else max(bin, firstBin[i - 1] + 1)).coerceAtMost(last)
        }
    }

    /** Called by the audio thread after every block. */
    public fun onBlock(processingNanos: Long, framesRead: Long, framesWritten: Long) {
        timing.add(processingNanos)
        if (timing.blocks >= blocksPerSecond) {
            meanMicros = timing.meanMicros
            p99Micros = timing.percentileMicros(0.99f)
            maxMicros = timing.maxMicros
            timing.reset()
        }
        inputPeak = max(inputPeak, pipeline.inputPeak)
        outputPeak = max(outputPeak, pipeline.outputPeak)
        if (++blocks < blocksPerPoint) return
        blocks = 0
        framePeak = max(framePeak, inputPeak)
        writing.inputWave[point] = inputPeak.coerceAtMost(1f)
        writing.outputWave[point] = outputPeak.coerceAtMost(1f)
        inputPeak = 0f
        outputPeak = 0f
        if (++point < TelemetryFrame.WAVE_POINTS) return
        point = 0
        publish(framesRead, framesWritten)
        framePeak = 0f
    }

    private fun publish(framesRead: Long, framesWritten: Long) {
        val frame = writing
        frame.sequence = ++sequence
        frame.inputDb = amplitudeToDb(pipeline.inputRms)
        frame.inputPeakDb = amplitudeToDb(framePeak)
        frame.outputDb = amplitudeToDb(pipeline.outputRms)
        frame.noiseDb = pipeline.noiseDb
        frame.reductionDb = pipeline.noiseReductionDb()
        frame.voiceProbability = pipeline.voiceProbability
        frame.voiceActive = pipeline.voiceActive
        frame.environment = pipeline.currentEnvironment
        frame.environmentConfidence = pipeline.environmentConfidence
        frame.mainsHz = pipeline.mainsHz
        frame.howlMuting = pipeline.isHowlMuting
        frame.howlDetections = pipeline.howlDetections
        frame.clippedSamples = pipeline.clippedSamples
        frame.invalidSamples = pipeline.invalidSamples
        frame.framesRead = framesRead
        frame.framesWritten = framesWritten
        frame.processingMeanMicros = meanMicros
        frame.processingP99Micros = p99Micros
        frame.processingMaxMicros = maxMicros
        fillBands(frame)
        writing = finished.getAndSet(frame)
    }

    private fun fillBands(frame: TelemetryFrame) {
        val power = pipeline.spectrumPower
        val noise = pipeline.spectrumNoise
        val gain = pipeline.spectrumGain
        for (band in 0 until TelemetryFrame.BANDS) {
            var input = 0f
            var estimate = 0f
            var output = 0f
            for (bin in firstBin[band] until max(firstBin[band + 1], firstBin[band] + 1)) {
                input += power[bin]
                estimate += noise[bin]
                output += power[bin] * gain[bin] * gain[bin]
            }
            frame.inputBands[band] = powerToDb(input * pipeline.spectrumScale)
            frame.noiseBands[band] = powerToDb(estimate * pipeline.spectrumScale)
            frame.outputBands[band] = powerToDb(output * pipeline.spectrumScale)
        }
    }

    /** The newest frame. For one reader thread only; the frame stays valid until the next call. */
    public fun latest(): TelemetryFrame {
        val next = finished.get()
        if (next.sequence > reading.sequence) reading = finished.getAndSet(reading)
        return reading
    }

    private companion object {
        const val LOWEST_HZ = 80f
        const val HIGHEST_HZ = 12_000f
    }
}
