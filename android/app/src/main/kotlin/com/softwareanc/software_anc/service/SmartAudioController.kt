package com.softwareanc.software_anc.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.softwareanc.audiocore.engine.DeviceKind
import com.softwareanc.audiocore.engine.AutomationMode
import com.softwareanc.audiocore.engine.Effect
import com.softwareanc.audiocore.engine.Event
import com.softwareanc.audiocore.engine.Failure
import com.softwareanc.audiocore.engine.Headphones
import com.softwareanc.audiocore.engine.Phase
import com.softwareanc.audiocore.engine.RoutePlan
import com.softwareanc.audiocore.engine.RoutePlanner
import com.softwareanc.audiocore.engine.RouteType
import com.softwareanc.audiocore.engine.SmartAudioMachine
import com.softwareanc.audiocore.engine.SmartSettings
import com.softwareanc.audiocore.engine.SmartState
import com.softwareanc.audiocore.engine.Timer
import com.softwareanc.audiocore.pipeline.VoicePipeline
import com.softwareanc.software_anc.audio.AudioEngine
import com.softwareanc.software_anc.audio.AudioFocus
import com.softwareanc.software_anc.audio.AudioSession
import com.softwareanc.software_anc.audio.DeviceMonitor
import com.softwareanc.software_anc.settings.SettingsStore

/**
 * Runs the [SmartAudioMachine] and carries out what it decides.
 *
 * One instance per process owns state, settings and engine. App, notification, tile and floating
 * control only send events and watch. Belongs to the main thread.
 */
class SmartAudioController(private val app: Context) {
    interface Listener {
        fun onStateChanged()
        fun onAppEvent(event: AppEvent) = Unit
    }

    /** True while the floating control is on screen. */
    var overlayVisible = false
        set(value) {
            if (field == value) return
            field = value
            record(AppEventType.OVERLAY_CHANGED, if (value) "Shown" else "Hidden")
            notifyListeners()
        }

    val store = SettingsStore(app)
    val devices = DeviceMonitor(app, store.salt) { send(Event.HeadphonesChanged(it)) }
    val engine = AudioEngine(app, devices, ::send)
    private val focus = AudioFocus(app) {
        record(AppEventType.AUDIO_FOCUS_CHANGED, if (it == Event.FocusRegained) "Regained" else "Lost")
        send(it)
    }
    private val alerts = StatusNotification(app)

    var state = SmartState()
        private set
    var settings: SmartSettings = store.load()
        private set
    val eventLog = ArrayDeque<AppEvent>()

    /** Route of the current or latest session. */
    var plan: RoutePlan? = null
        private set

    private val main = Handler(Looper.getMainLooper())
    private val listeners = LinkedHashSet<Listener>()
    private val queue = ArrayDeque<Event>()
    private var working = false
    private var service: SmartAudioService? = null
    private var pending: Headphones? = null

    fun start() {
        engine.sound = settings.sound
        state = state.copy(policy = settings.policy, armed = store.armed, permissionGranted = isGranted(Manifest.permission.RECORD_AUDIO))
        devices.start()
        send(Event.HeadphonesFound(devices.connected()))
    }

    fun addListener(listener: Listener) = listeners.add(listener)
    fun removeListener(listener: Listener) = listeners.remove(listener)

    // --- Things that happen -----------------------------------------------------------------

    fun send(event: Event) {
        check(Looper.myLooper() == Looper.getMainLooper())
        queue.add(event)
        if (working) return
        working = true
        try {
            while (queue.isNotEmpty()) step(queue.removeFirst())
        } finally {
            working = false
        }
    }

    private fun step(event: Event) {
        val before = state
        val (after, effects) = SmartAudioMachine.reduce(before, event)
        state = after
        if (before.phase != after.phase) Log.i(TAG, "${before.phase} -> ${after.phase}")
        if (event is Event.EngineFailed) record(AppEventType.ENGINE_ERROR, event.failure.name)
        effects.forEach(::carryOut)
        recordPhase(before, after)
        if (after.armed && !before.armed) store.armed = true
        if (!after.inSession || after.phase == Phase.PAUSED) focus.release()
        rememberSession(after)
        applySound()
        syncService()
        if (before != after) {
            SmartTileService.refresh(app)
            notifyListeners()
        }
    }

    private fun carryOut(effect: Effect) {
        when (effect) {
            is Effect.Open -> open(effect.headphones)
            Effect.Close -> {
                pending = null
                engine.close()
            }
            is Effect.StartTimer -> {
                main.removeCallbacksAndMessages(effect.timer)
                main.postAtTime({ send(Event.TimerFired(effect.timer)) }, effect.timer, android.os.SystemClock.uptimeMillis() + effect.millis)
            }
            is Effect.CancelTimer -> main.removeCallbacksAndMessages(effect.timer)
            is Effect.AnnounceConnected -> {
                record(AppEventType.DEVICE_CONNECTED, effect.headphones.name)
                when (effect.headphones.kind) {
                    DeviceKind.BLUETOOTH -> record(AppEventType.BLUETOOTH_CONNECTED, effect.headphones.name)
                    DeviceKind.WIRED -> record(AppEventType.WIRED_CONNECTED, effect.headphones.name)
                    DeviceKind.USB -> Unit
                }
            }
            is Effect.AnnounceDisconnected -> record(AppEventType.DEVICE_DISCONNECTED, effect.headphones.name)
            is Effect.PromptStart -> alerts.promptStart(effect.headphones)
        }
    }

    // --- Opening the microphone ---------------------------------------------------------------

    private fun open(headphones: Headphones) {
        if (!isGranted(Manifest.permission.RECORD_AUDIO)) return send(Event.EngineFailed(Failure.PERMISSION_MISSING))
        pending = headphones
        if (service == null) startService() else openPending()
    }

    /** The microphone is opened only while the notification that announces it is on screen. */
    private fun openPending() {
        val headphones = pending ?: return
        val service = service ?: return
        pending = null
        if (!service.showForeground(microphone = true)) return send(Event.EngineFailed(Failure.BLOCKED_BY_ANDROID))
        if (!focus.request()) return send(Event.EngineFailed(Failure.AUDIO_FOCUS_DENIED))
        val plan = RoutePlanner.plan(headphones, settings.microphoneFor(headphones))?.let(::withNativeRate)
            ?: return send(Event.EngineFailed(Failure.UNSUPPORTED_DEVICE))
        this.plan = plan
        record(AppEventType.ROUTE_CHANGED, "${headphones.name}, ${if (plan.type == RouteType.CALL) "call link" else "media"}")
        engine.sound = settings.soundFor(headphones)
        engine.open(plan)
    }

    /** Matching the phone's own rate avoids a second resampler and its delay. */
    private fun withNativeRate(plan: RoutePlan): RoutePlan {
        val native = AudioSession.nativeRate(app.getSystemService(AudioManager::class.java))
        return if (plan.type == RouteType.MEDIA && native in VoicePipeline.SUPPORTED_SAMPLE_RATES) plan.copy(sampleRate = native!!) else plan
    }

    // --- Service ------------------------------------------------------------------------------

    private val needsService: Boolean
        get() = settings.mode != AutomationMode.OFF || state.inSession || pending != null || state.phase == Phase.DEVICE_DISCONNECTED

    private fun startService() {
        try {
            app.startForegroundService(SmartAudioService.intent(app))
        } catch (e: IllegalStateException) {
            // Android 12 and later refuse this for apps in the background.
            Log.w(TAG, "Android refused to start the service: ${e.message}")
            if (pending != null) {
                pending = null
                send(Event.EngineFailed(Failure.BLOCKED_BY_ANDROID))
            }
        }
    }

    /**
     * Starts the service if the settings ask for it. Called where Android allows it: with the app
     * on screen, after start-up and from the Quick Settings tile. Repeating it while the app is on
     * screen also renews the permission to use the microphone later from the background.
     */
    fun ensureService() {
        if (needsService) startService()
    }

    fun onServiceStarted(service: SmartAudioService, restartedByAndroid: Boolean) {
        this.service = service
        service.showForeground(microphone = state.usesMicrophone && pending == null)
        if (restartedByAndroid) recover()
        openPending()
        syncService()
        notifyListeners()
    }

    fun onServiceStopped(service: SmartAudioService) {
        if (this.service === service) this.service = null
    }

    private fun recover() {
        val key = store.runningSession
        record(AppEventType.SERVICE_RECOVERED, if (key == null) "Standby" else "With a session")
        if (key != null) send(Event.Recovered(key))
    }

    private fun syncService() {
        val service = service ?: return
        if (needsService) service.showForeground(microphone = state.usesMicrophone) else service.finish()
    }

    // --- Settings -----------------------------------------------------------------------------

    fun updateSettings(change: (SmartSettings) -> SmartSettings) {
        val before = settings
        val after = change(before)
        if (after == before) return
        settings = after
        store.save(after)
        if (after.policy != before.policy) send(Event.PolicyChanged(after.policy))
        state.device?.let { if (after.microphoneFor(it) != before.microphoneFor(it)) send(Event.RouteChoiceChanged) }
        applySound()
        if (after.mode != AutomationMode.OFF && service == null) startService() else syncService()
        notifyListeners()
    }

    /** Plays the untouched sound for comparison. Not stored: every start of the app begins with processing on. */
    fun setBypass(bypass: Boolean) {
        engine.bypass = bypass
        notifyListeners()
    }

    fun resetCapsulePosition() {
        store.resetCapsulePosition()
        notifyListeners()
    }

    private fun applySound() {
        val sound = settings.soundFor(state.device)
        if (engine.sound != sound) engine.sound = sound
    }

    fun onPermissionsChanged() {
        val granted = isGranted(Manifest.permission.RECORD_AUDIO)
        if (granted != state.permissionGranted) send(Event.PermissionChanged(granted))
        syncService()
        notifyListeners()
    }

    fun isGranted(permission: String): Boolean = app.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    // --- Bookkeeping --------------------------------------------------------------------------

    private fun rememberSession(state: SmartState) {
        val key = state.device?.key.takeIf { state.inSession && state.phase != Phase.PAUSED }
        if (key != store.runningSession) store.runningSession = key
    }

    private fun recordPhase(before: SmartState, after: SmartState) {
        if (before.phase == after.phase) return
        when (after.phase) {
            Phase.PREPARING -> record(AppEventType.ENGINE_STARTING, after.device?.name.orEmpty())
            Phase.ACTIVE -> if (before.phase != Phase.INTERRUPTED) {
                record(AppEventType.ENGINE_STARTED, after.device?.name.orEmpty())
                after.device?.let { device -> updateSettings { it.remembering(device, System.currentTimeMillis()) } }
            }
            Phase.PAUSED, Phase.INTERRUPTED -> record(AppEventType.ENGINE_PAUSED, after.interruption?.name ?: "By the user")
            Phase.PERMISSION_REQUIRED, Phase.OS_RESTRICTED -> record(AppEventType.PERMISSION_REQUIRED, after.phase.name)
            else -> if (before.inSession && !after.inSession) record(AppEventType.ENGINE_STOPPED, "")
        }
        if (before.phase == Phase.OS_RESTRICTED) alerts.cancelPrompt()
    }

    fun record(type: AppEventType, detail: String) {
        val event = AppEvent(type, detail, System.currentTimeMillis())
        eventLog.addLast(event)
        if (eventLog.size > MAX_EVENTS) eventLog.removeFirst()
        listeners.toList().forEach { it.onAppEvent(event) }
    }

    private fun notifyListeners() = listeners.toList().forEach { it.onStateChanged() }

    private companion object {
        const val TAG = "SmartAudio"
        const val MAX_EVENTS = 100
    }
}
