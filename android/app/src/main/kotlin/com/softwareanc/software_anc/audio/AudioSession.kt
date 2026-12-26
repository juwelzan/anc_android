package com.softwareanc.software_anc.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.media.MediaRecorder
import android.os.Process
import com.softwareanc.audiocore.engine.BufferController
import com.softwareanc.audiocore.engine.ElasticResampler
import com.softwareanc.audiocore.engine.Failure
import com.softwareanc.audiocore.engine.FrameTime
import com.softwareanc.audiocore.engine.LatencyMath
import com.softwareanc.audiocore.engine.RoutePlan
import com.softwareanc.audiocore.engine.RouteType
import com.softwareanc.audiocore.pipeline.ProcessingConfig
import com.softwareanc.audiocore.pipeline.Telemetry
import com.softwareanc.audiocore.pipeline.TelemetryFrame
import com.softwareanc.audiocore.pipeline.VoicePipeline
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.math.max
import kotlin.math.min

class EngineException(val failure: Failure, message: String) : Exception(message)

/**
 * One open microphone, one open output and the thread that moves sound between them.
 *
 * The thread waits for microphone data, processes one block and hands it on. It never allocates,
 * locks or waits for anything else.
 */
class AudioSession private constructor(
    private val record: AudioRecord,
    private val track: AudioTrack,
    private val pipeline: VoicePipeline,
    private val burst: Int,
    maxBuffer: Int,
) {
    val sampleRate: Int = record.sampleRate
    val lowLatencyOutput: Boolean = track.performanceMode == AudioTrack.PERFORMANCE_MODE_LOW_LATENCY
    val recordingSessionId: Int = record.audioSessionId

    private val telemetry = Telemetry(pipeline)
    private val buffer = BufferController(sampleRate, burst, max(2 * burst, sampleRate * START_BUFFER_MS / 1000), maxBuffer)
    private val firstAudio = CountDownLatch(1)
    private val thread = Thread(::run, "audio-io")

    @Volatile
    private var running = true

    /** Set when the thread ended by itself. */
    @Volatile
    var failure: Failure? = null
        private set

    @Volatile
    var underruns: Int = 0
        private set

    /** Blocks skipped to get rid of a backlog, for example after the phone was very busy. */
    @Volatile
    var droppedBlocks: Int = 0
        private set

    @Volatile
    var bufferedFrames: Int = 0
        private set

    var sound: ProcessingConfig by pipeline::config
    var bypass: Boolean by pipeline::bypass

    /** Starts muted. Sound is let through only after the route was checked, see [AudioEngine]. */
    var muted: Boolean by pipeline::muted

    val outputDevice: AudioDeviceInfo? get() = track.routedDevice
    val inputDevice: AudioDeviceInfo? get() = record.routedDevice

    /** For the control thread only. */
    fun telemetry(): TelemetryFrame = telemetry.latest()

    fun start(): Boolean {
        thread.start()
        return firstAudio.await(START_TIMEOUT_MS, TimeUnit.MILLISECONDS) && failure == null
    }

    private fun run() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        try {
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                failure = Failure.MICROPHONE_UNAVAILABLE
                return
            }
            track.play()
            transfer()
        } catch (_: IllegalStateException) {
            // The stream was closed under us, or Android took the device away.
            if (running) failure = Failure.STREAM_LOST
        } finally {
            firstAudio.countDown()
        }
    }

    private fun transfer() {
        val block = pipeline.block
        val input = FloatArray(block)
        val processed = FloatArray(block)
        val output = FloatArray(ElasticResampler.outputCapacity(block))
        val silence = FloatArray(buffer.target + sampleRate / 10)
        val resampler = ElasticResampler()
        val maxBacklog = sampleRate * MAX_BACKLOG_MS / 1000
        var framesRead = 0L
        var framesWritten = 0L
        var knownUnderruns = track.underrunCount

        framesWritten += track.write(silence, 0, buffer.target, AudioTrack.WRITE_NON_BLOCKING).coerceAtLeast(0)
        while (running) {
            var filled = 0
            while (filled < block) {
                val n = record.read(input, filled, block - filled, AudioRecord.READ_BLOCKING)
                if (n <= 0) {
                    if (running) failure = Failure.STREAM_LOST
                    return
                }
                filled += n
            }
            framesRead += block
            if (framesRead == block.toLong()) firstAudio.countDown()

            val started = System.nanoTime()
            pipeline.process(input, processed)
            val nanos = System.nanoTime() - started

            // Both counters wrap around after a day; their difference does not care.
            var level = framesWritten.toInt() - track.playbackHeadPosition
            val seen = track.underrunCount
            if (seen != knownUnderruns) {
                knownUnderruns = seen
                underruns++
                buffer.onUnderrun()
                // The gap has already been heard. Refill at once, or it repeats until the buffer has recovered.
                val missing = (buffer.target - level).coerceIn(0, silence.size)
                val padded = track.write(silence, 0, missing, AudioTrack.WRITE_NON_BLOCKING).coerceAtLeast(0)
                framesWritten += padded
                level += padded
            }
            resampler.ratio = buffer.update(level, block)
            if (level > buffer.target + maxBacklog) {
                droppedBlocks++
            } else {
                val count = resampler.process(processed, block, output)
                val written = track.write(output, 0, count, AudioTrack.WRITE_NON_BLOCKING)
                if (written < 0) {
                    if (running) failure = Failure.STREAM_LOST
                    return
                }
                framesWritten += written
            }
            bufferedFrames = level
            telemetry.onBlock(nanos, framesRead, framesWritten)
        }
    }

    private val recordTime = AudioTimestamp()
    private val trackTime = AudioTimestamp()
    private val captured = FrameTime()
    private val presented = FrameTime()

    /** Measured time from microphone to headphones, or null while Android has no time stamps yet. */
    fun latencyMs(frame: TelemetryFrame): Float? {
        if (frame.framesRead == 0L) return null
        if (record.getTimestamp(recordTime, AudioTimestamp.TIMEBASE_MONOTONIC) != AudioRecord.SUCCESS) return null
        if (!track.getTimestamp(trackTime) || trackTime.framePosition == 0L) return null
        captured.frame = recordTime.framePosition
        captured.nanos = recordTime.nanoTime
        presented.frame = trackTime.framePosition
        presented.nanos = trackTime.nanoTime
        val latency = LatencyMath.endToEndMs(
            captured, presented, frame.framesRead, frame.framesWritten, pipeline.latencySamples, sampleRate, sampleRate,
        )
        return latency.takeIf { it in 0f..5000f }
    }

    /** Releases microphone and output. Returns only after both are closed. */
    fun close() {
        running = false
        muted = true
        // Stopping the recorder makes a waiting read return at once.
        runCatching { record.stop() }
        thread.join(CLOSE_TIMEOUT_MS)
        runCatching { track.pause() }
        runCatching { track.flush() }
        record.release()
        track.release()
    }

    companion object {
        private const val START_TIMEOUT_MS = 3000L
        private const val CLOSE_TIMEOUT_MS = 1000L
        private const val START_BUFFER_MS = 20
        private const val MAX_BUFFER_MS = 150
        private const val MAX_BACKLOG_MS = 40
        private const val BYTES_PER_SAMPLE = 4

        /** @throws EngineException if microphone or output cannot be opened. */
        @SuppressLint("MissingPermission") // The controller checks it and Android enforces it.
        fun open(plan: RoutePlan, sound: ProcessingConfig, devices: DeviceMonitor, burst: Int): AudioSession {
            val rate = plan.sampleRate
            val call = plan.type == RouteType.CALL
            val pipeline = VoicePipeline(rate, sound).apply { muted = true }
            val record = openMicrophone(rate, call)
            plan.input?.let(devices::find)?.let(record::setPreferredDevice)
            val track = try {
                openOutput(rate, call)
            } catch (e: EngineException) {
                record.release()
                throw e
            }
            devices.find(plan.output)?.let(track::setPreferredDevice)
            return AudioSession(record, track, pipeline, burst, rate * MAX_BUFFER_MS / 1000)
        }

        @SuppressLint("MissingPermission")
        private fun openMicrophone(rate: Int, call: Boolean): AudioRecord {
            val smallest = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT)
            if (smallest <= 0) throw EngineException(Failure.UNSUPPORTED_DEVICE, "Microphone does not support $rate Hz")
            // The recognition source asks for sound without the phone's own noise filters and level control.
            val source = if (call) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.VOICE_RECOGNITION
            val record = try {
                AudioRecord.Builder()
                    .setAudioSource(source)
                    .setAudioFormat(
                        AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT).build(),
                    )
                    .setBufferSizeInBytes(max(smallest, rate / 5 * BYTES_PER_SAMPLE))
                    .build()
            } catch (e: UnsupportedOperationException) {
                throw EngineException(Failure.MICROPHONE_UNAVAILABLE, e.message.orEmpty())
            } catch (e: SecurityException) {
                throw EngineException(Failure.PERMISSION_MISSING, e.message.orEmpty())
            }
            if (record.state != AudioRecord.STATE_INITIALIZED) {
                record.release()
                throw EngineException(Failure.MICROPHONE_UNAVAILABLE, "Microphone could not be opened")
            }
            return record
        }

        private fun openOutput(rate: Int, call: Boolean): AudioTrack {
            val smallest = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
            if (smallest <= 0) throw EngineException(Failure.UNSUPPORTED_DEVICE, "Output does not support $rate Hz")
            val track = try {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(if (call) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
                    )
                    .setAudioFormat(
                        AudioFormat.Builder().setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT).build(),
                    )
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .setBufferSizeInBytes(max(smallest, rate * (MAX_BUFFER_MS + 2 * MAX_BACKLOG_MS) / 1000 * BYTES_PER_SAMPLE))
                    .build()
            } catch (e: UnsupportedOperationException) {
                throw EngineException(Failure.OUTPUT_UNAVAILABLE, e.message.orEmpty())
            }
            if (track.state != AudioTrack.STATE_INITIALIZED) {
                track.release()
                throw EngineException(Failure.OUTPUT_UNAVAILABLE, "Output could not be opened")
            }
            // Otherwise Android waits until the whole buffer is full before it starts to play.
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                track.setStartThresholdInFrames(min(rate * START_BUFFER_MS / 1000, track.bufferSizeInFrames))
            }
            return track
        }

        /** How many frames the output consumes at once. */
        fun outputBurst(audio: AudioManager): Int =
            audio.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)?.toIntOrNull()?.takeIf { it in 32..8192 } ?: 480

        fun nativeRate(audio: AudioManager): Int? = audio.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)?.toIntOrNull()
    }
}
