package com.softwareanc.software_anc.bridge

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import com.softwareanc.audiocore.engine.AutomationMode
import com.softwareanc.audiocore.engine.DisconnectAction
import com.softwareanc.audiocore.engine.Event
import com.softwareanc.audiocore.engine.Phase
import com.softwareanc.audiocore.pipeline.ProcessingConfig
import com.softwareanc.software_anc.audio.AudioSession
import com.softwareanc.software_anc.service.AppEvent
import com.softwareanc.software_anc.service.SmartAudioController
import io.flutter.plugin.common.BinaryMessenger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformLatest

/**
 * Connects the Flutter interface to the controller while the app's screen exists.
 *
 * It holds no state worth keeping: closing the screen drops it, opening a new one asks the running
 * controller for its current status.
 */
class FlutterBridge(private val activity: Activity, private val controller: SmartAudioController) : SmartAudioApi {
    private val visible = MutableStateFlow(false)
    private val requests = HashMap<Int, CompletableDeferred<Boolean>>()
    private var nextRequest = 100

    fun attach(messenger: BinaryMessenger) = SmartAudioApi.setUp(messenger, this)

    fun detach(messenger: BinaryMessenger) {
        SmartAudioApi.setUp(messenger, null)
        requests.values.forEach { it.cancel() }
        requests.clear()
    }

    fun onVisible(isVisible: Boolean) {
        visible.value = isVisible
    }

    // --- Status -------------------------------------------------------------------------------

    override fun getStatus(): AppStatus = statusOf(
        controller.state, controller.settings, controller.plan, permissions(), controller.overlayVisible,
        controller.engine.bypass, controller.store.onboardingDone,
    )

    private fun permissions() = PermissionStatus(
        microphone = controller.isGranted(Manifest.permission.RECORD_AUDIO),
        bluetooth = Build.VERSION.SDK_INT < 31 || controller.isGranted(Manifest.permission.BLUETOOTH_CONNECT),
        notifications = Build.VERSION.SDK_INT < 33 || controller.isGranted(Manifest.permission.POST_NOTIFICATIONS),
        overlay = Settings.canDrawOverlays(activity),
        batteryUnrestricted = activity.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(activity.packageName),
    )

    override fun getPhoneInfo(): PhoneInfo {
        val audio = activity.getSystemService(AudioManager::class.java)
        return PhoneInfo(
            model = "${Build.MANUFACTURER} ${Build.MODEL}",
            androidVersion = Build.VERSION.RELEASE,
            apiLevel = Build.VERSION.SDK_INT.toLong(),
            hasAutostartSetting = activity.packageManager.resolveActivity(AUTOSTART, 0) != null,
            lowLatencyAudio = activity.packageManager.hasSystemFeature(PackageManager.FEATURE_AUDIO_LOW_LATENCY),
            outputSampleRate = (AudioSession.nativeRate(audio) ?: 0).toLong(),
            outputBurst = AudioSession.outputBurst(audio).toLong(),
            callLinkSelection = Build.VERSION.SDK_INT >= 31,
            silenceDetection = Build.VERSION.SDK_INT >= 29,
        )
    }

    override fun getEvents(): List<NativeEvent> = controller.eventLog.map { it.toApi() }

    override fun watchStatus(): Flow<AppStatus> = callbackFlow {
        val listener = object : SmartAudioController.Listener {
            override fun onStateChanged() {
                trySend(getStatus())
            }
        }
        controller.addListener(listener)
        trySend(getStatus())
        awaitClose { controller.removeListener(listener) }
    }.conflate()

    override fun watchEvents(): Flow<NativeEvent> = callbackFlow {
        val listener = object : SmartAudioController.Listener {
            override fun onStateChanged() = Unit
            override fun onAppEvent(event: AppEvent) {
                trySend(event.toApi())
            }
        }
        controller.addListener(listener)
        awaitClose { controller.removeListener(listener) }
    }

    /** Nothing runs here while the app is hidden or no session is active. */
    @OptIn(ExperimentalCoroutinesApi::class)
    override fun watchLiveData(): Flow<LiveData> =
        combine(visible, watchStatus().map { it.phase == EnginePhase.ACTIVE }.distinctUntilChanged()) { seen, active -> seen && active }
            .distinctUntilChanged()
            .transformLatest { running ->
                if (!running) return@transformLatest
                controller.engine.setViewing(this@FlutterBridge, true)
                try {
                    var last = -1L
                    while (true) {
                        val live = controller.engine.live
                        if (live != null && live.sequence != last) {
                            last = live.sequence
                            emit(live.toApi())
                        }
                        delay(LIVE_INTERVAL_MS)
                    }
                } finally {
                    controller.engine.setViewing(this@FlutterBridge, false)
                }
            }

    // --- Commands -----------------------------------------------------------------------------

    override fun start() = controller.send(Event.UserStart)
    override fun pause() = controller.send(Event.UserPause)
    override fun stop() = controller.send(Event.UserStop)

    override fun setAutomation(automation: AutomationSetting) =
        controller.updateSettings { it.copy(mode = automation.mapped<AutomationMode>()) }

    override fun setDisconnectAction(action: DisconnectSetting) =
        controller.updateSettings { it.copy(onDisconnect = action.mapped<DisconnectAction>()) }

    override fun setMode(mode: SoundMode) = controller.updateSettings {
        val current = it.soundFor(controller.state.device)
        // "Custom" starts from what is set now instead of jumping somewhere else.
        val next = if (mode == SoundMode.CUSTOM) current.copy(mode = mode.mapped()) else ProcessingConfig.preset(mode.mapped())
        it.withSound(controller.state.device, next)
    }

    override fun setSound(sound: SoundSettings) = controller.updateSettings { it.withSound(controller.state.device, sound.toCore()) }

    override fun setKind(kind: KindSettings) =
        controller.updateSettings { it.copy(kinds = it.kinds + (kind.kind.mapped<com.softwareanc.audiocore.engine.DeviceKind>() to kind.toCore())) }

    override fun setDevice(device: DeviceSettings) = controller.updateSettings { it.withDevice(device.toCore()) }
    override fun forgetDevice(key: String) = controller.updateSettings { it.copy(devices = it.devices - key) }
    override fun setCapsule(options: CapsuleOptions) = controller.updateSettings { it.copy(capsule = options.toCore()) }
    override fun resetCapsulePosition() = controller.resetCapsulePosition()
    override fun setBypass(bypass: Boolean) = controller.setBypass(bypass)

    override fun finishOnboarding() {
        controller.store.onboardingDone = true
        controller.onPermissionsChanged()
    }

    // --- Permissions and system pages ---------------------------------------------------------

    override suspend fun requestPermission(permission: AppPermission): Boolean {
        val name = when (permission) {
            AppPermission.MICROPHONE -> Manifest.permission.RECORD_AUDIO
            AppPermission.BLUETOOTH -> if (Build.VERSION.SDK_INT >= 31) Manifest.permission.BLUETOOTH_CONNECT else return true
            AppPermission.NOTIFICATIONS -> if (Build.VERSION.SDK_INT >= 33) Manifest.permission.POST_NOTIFICATIONS else return true
        }
        if (controller.isGranted(name)) return true
        val code = nextRequest++
        val answer = CompletableDeferred<Boolean>()
        requests[code] = answer
        activity.requestPermissions(arrayOf(name), code)
        return answer.await()
    }

    fun onPermissionResult(code: Int, results: IntArray): Boolean {
        val answer = requests.remove(code) ?: return false
        controller.onPermissionsChanged()
        answer.complete(results.isNotEmpty() && results[0] == PackageManager.PERMISSION_GRANTED)
        return true
    }

    @SuppressLint("BatteryLife") // Opens the list of all apps; the app never asks for the exemption itself.
    override fun openSystemPage(page: SystemPage) {
        val app = Uri.fromParts("package", activity.packageName, null)
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app)
        val intent = when (page) {
            SystemPage.OVERLAY -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, app)
            SystemPage.APP_DETAILS -> details
            SystemPage.NOTIFICATIONS -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName)
            SystemPage.BATTERY -> Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
            SystemPage.AUTOSTART -> AUTOSTART
        }
        try {
            activity.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            activity.startActivity(details)
        } catch (_: SecurityException) {
            activity.startActivity(details)
        }
    }

    private companion object {
        const val LIVE_INTERVAL_MS = 50L

        /** Xiaomi, Redmi and Poco phones end background apps that are not listed here. */
        val AUTOSTART: Intent = Intent().setComponent(
            ComponentName("com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity"),
        )
    }
}
