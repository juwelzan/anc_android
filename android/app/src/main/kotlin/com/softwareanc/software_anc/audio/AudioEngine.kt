package com.softwareanc.software_anc.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.softwareanc.audiocore.dsp.Environment
import com.softwareanc.audiocore.engine.Event
import com.softwareanc.audiocore.engine.Failure
import com.softwareanc.audiocore.engine.RoutePlan
import com.softwareanc.audiocore.engine.RouteType
import com.softwareanc.audiocore.engine.Transport
import com.softwareanc.audiocore.pipeline.ProcessingConfig
import com.softwareanc.audiocore.pipeline.TelemetryFrame
import com.softwareanc.audiocore.pipeline.VoicePipeline

/** An unchanging picture of the running engine, safe to hand to any thread. */
class LiveStatus(
    frame: TelemetryFrame,
    session: AudioSession,
    val route: RoutePlan,
    val inputName: String,
    val outputName: String,
    val latencyMs: Float?,
) {
    val sequence: Long = frame.sequence
    val inputDb: Float = frame.inputDb
    val inputPeakDb: Float = frame.inputPeakDb
    val outputDb: Float = frame.outputDb
    val noiseDb: Float = frame.noiseDb
    val reductionDb: Float = frame.reductionDb
    val voiceProbability: Float = frame.voiceProbability
    val voiceActive: Boolean = frame.voiceActive
    val environment: Environment = frame.environment
    val environmentConfidence: Float = frame.environmentConfidence
    val mainsHz: Float = frame.mainsHz
    val howlMuting: Boolean = frame.howlMuting
    val howlDetections: Int = frame.howlDetections
    val clippedSamples: Long = frame.clippedSamples
    val inputBands: FloatArray = frame.inputBands.clone()
    val noiseBands: FloatArray = frame.noiseBands.clone()
    val outputBands: FloatArray = frame.outputBands.clone()
    val inputWave: FloatArray = frame.inputWave.clone()
    val outputWave: FloatArray = frame.outputWave.clone()
    val processingMeanMicros: Float = frame.processingMeanMicros
    val processingP99Micros: Float = frame.processingP99Micros
    val processingMaxMicros: Float = frame.processingMaxMicros
    val blockMicros: Float = VoicePipeline.fftSizeFor(session.sampleRate) / 8 * 1e6f / session.sampleRate
    val sampleRate: Int = session.sampleRate
    val lowLatencyOutput: Boolean = session.lowLatencyOutput
    val bufferMs: Float = session.bufferedFrames * 1000f / session.sampleRate
    val underruns: Int = session.underruns
    val droppedBlocks: Int = session.droppedBlocks
    val muted: Boolean = session.muted
}

/**
 * Opens and closes audio sessions, one at a time, and watches the running one.
 *
 * All slow work happens on one control thread, so sessions can never overlap. Results are reported
 * on the main thread and only for the session that is still wanted.
 */
class AudioEngine(private val context: Context, private val devices: DeviceMonitor, private val onEvent: (Event) -> Unit) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private val main = Handler(Looper.getMainLooper())
    private val control = Handler(HandlerThread("audio-control").apply { start() }.looper)
    private val callLink = CallLink(context, devices)

    @Volatile
    private var wanted = 0
    private var counter = 0

    @Volatile
    private var session: AudioSession? = null
    private var plan: RoutePlan? = null
    private var watchingNoise = false
    private var routeDeadline = 0L
    private var blockedSince = 0L
    private var reportedSilence = false

    /** The headphones are being removed. This session stays silent whatever Android reports next. */
    @Volatile
    private var headphonesLeaving = false

    @Volatile
    private var recordings: List<AudioRecordingConfiguration> = emptyList()

    /** The newest measurements, or null while nothing runs. */
    @Volatile
    var live: LiveStatus? = null
        private set

    private val viewers = java.util.concurrent.CopyOnWriteArraySet<Any>()

    /** Says that [viewer] shows live meters. Without viewers the engine measures only once a second. */
    fun setViewing(viewer: Any, viewing: Boolean) {
        if (viewing) viewers.add(viewer) else viewers.remove(viewer)
    }

    /** Settings that take effect at once, also in a running session. */
    @Volatile
    var sound: ProcessingConfig = ProcessingConfig()
        set(value) {
            field = value
            session?.sound = value
        }

    @Volatile
    var bypass: Boolean = false
        set(value) {
            field = value
            session?.bypass = value
        }

    private val becomingNoisy = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            // Sent before the sound moves to the speaker, where it would feed back into the microphone.
            headphonesLeaving = true
            session?.muted = true
        }
    }

    private val recordingCallback = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>) {
            recordings = configs
        }
    }

    fun open(plan: RoutePlan) {
        val id = ++counter
        wanted = id
        control.post { openNow(id, plan) }
    }

    fun close() {
        wanted = 0
        session?.muted = true
        control.post(::closeNow)
    }

    private fun openNow(id: Int, plan: RoutePlan) {
        if (wanted != id) return
        closeNow()
        try {
            if (plan.type == RouteType.CALL && !callLink.connect(plan.output) { wanted == id }) {
                throw EngineException(Failure.CALL_LINK_FAILED, "The headset did not open its call link")
            }
            if (wanted != id) return closeNow()
            report(id, Event.EngineOpening)
            this.plan = plan
            val opened = AudioSession.open(plan, sound, devices, AudioSession.outputBurst(audio))
            opened.bypass = bypass
            session = opened
            watch()
            if (!opened.start()) throw EngineException(opened.failure ?: Failure.MICROPHONE_UNAVAILABLE, "No sound arrived")
            routeDeadline = SystemClock.elapsedRealtime() + ROUTE_TIMEOUT_MS
            report(id, Event.EngineStarted)
            control.post { supervise(id) }
        } catch (e: EngineException) {
            Log.w(TAG, "Session failed: ${e.failure} (${e.message})")
            closeNow()
            report(id, Event.EngineFailed(e.failure))
        }
    }

    private fun watch() {
        reportedSilence = false
        blockedSince = 0L
        headphonesLeaving = false
        watchingNoise = true
        context.registerReceiver(becomingNoisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        audio.registerAudioRecordingCallback(recordingCallback, control)
    }

    private fun closeNow() {
        live = null
        if (watchingNoise) {
            watchingNoise = false
            context.unregisterReceiver(becomingNoisy)
            audio.unregisterAudioRecordingCallback(recordingCallback)
            recordings = emptyList()
        }
        session?.close()
        session = null
        plan = null
        callLink.disconnect()
    }

    /** Runs a few times a second beside the audio thread, which must not be bothered with this. */
    private fun supervise(id: Int) {
        val session = session
        val plan = plan
        if (wanted != id || session == null || plan == null) return
        val failure = session.failure ?: checkRoute(session, plan) ?: checkMicrophone(id, session)
        if (failure != null) {
            Log.w(TAG, "Session ended: $failure")
            closeNow()
            report(id, Event.EngineFailed(failure))
            return
        }
        val frame = session.telemetry()
        live = LiveStatus(frame, session, plan, nameOf(session.inputDevice), nameOf(session.outputDevice), session.latencyMs(frame))
        control.postDelayed({ supervise(id) }, if (viewers.isNotEmpty() || session.muted) VIEWED_INTERVAL_MS else QUIET_INTERVAL_MS)
    }

    /** Lets sound out only while it demonstrably goes to headphones. */
    private fun checkRoute(session: AudioSession, plan: RoutePlan): Failure? {
        if (plan.output.id < 0) return null // Simulated headphones of the debug build stay silent.
        val transport = session.outputDevice?.let { DeviceMonitor.transportOf(it.type) }
        val safe = transport != null && transport !in OPEN_AIR && !headphonesLeaving
        if (session.muted == safe) session.muted = !safe
        if (safe) {
            routeDeadline = SystemClock.elapsedRealtime() + ROUTE_TIMEOUT_MS
            return null
        }
        return Failure.OUTPUT_UNAVAILABLE.takeIf { SystemClock.elapsedRealtime() > routeDeadline }
    }

    /** Finds out whether Android feeds us silence, and why. */
    private fun checkMicrophone(id: Int, session: AudioSession): Failure? {
        if (Build.VERSION.SDK_INT < 29) return null
        val silenced = recordings.any { it.clientAudioSessionId == session.recordingSessionId && it.isClientSilenced }
        val usedByOthers = recordings.size > 1 || audio.mode == AudioManager.MODE_IN_CALL
        if (silenced && !usedByOthers && !reportedSilence) {
            val now = SystemClock.elapsedRealtime()
            if (blockedSince == 0L) blockedSince = now
            return Failure.BLOCKED_BY_ANDROID.takeIf { now - blockedSince > BLOCKED_AFTER_MS }
        }
        blockedSince = 0L
        if (silenced != reportedSilence) {
            reportedSilence = silenced
            report(id, Event.MicrophoneSilenced(silenced))
        }
        return null
    }

    private fun nameOf(device: android.media.AudioDeviceInfo?): String {
        val port = device?.let(devices::describe) ?: return ""
        return when (port.transport) {
            Transport.PHONE_MICROPHONE -> "Phone microphone"
            Transport.PHONE_SPEAKER -> "Phone speaker"
            Transport.PHONE_EARPIECE -> "Phone earpiece"
            Transport.WIRED_HEADSET -> if (port.isOutput) "Wired headset" else "Headset microphone"
            Transport.WIRED_HEADPHONES -> "Wired headphones"
            else -> port.name.ifBlank { "Audio device" }
        }
    }

    private fun report(id: Int, event: Event) {
        main.post { if (wanted == id) onEvent(event) }
    }

    private companion object {
        const val TAG = "AudioEngine"
        const val VIEWED_INTERVAL_MS = 50L
        const val QUIET_INTERVAL_MS = 1000L
        const val ROUTE_TIMEOUT_MS = 4000L
        const val BLOCKED_AFTER_MS = 700L
        val OPEN_AIR = setOf(Transport.PHONE_SPEAKER, Transport.PHONE_EARPIECE)
    }
}
