package com.softwareanc.software_anc.service

import android.Manifest
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.os.Build
import android.os.IBinder
import android.util.Log
import com.softwareanc.audiocore.engine.AutomationMode
import com.softwareanc.audiocore.engine.Event
import com.softwareanc.software_anc.controller
import com.softwareanc.software_anc.overlay.CapsuleController

/**
 * Keeps the process alive while the user wants the app ready or running, with a notification that
 * says so. It holds no logic of its own; see [SmartAudioController].
 */
class SmartAudioService : Service() {
    private val notification by lazy { StatusNotification(this) }
    private val capsule by lazy { CapsuleController(this, controller) }
    private var shownType: Int? = null
    private var finished = false

    override fun onCreate() {
        super.onCreate()
        capsule.attach()
    }

    override fun onConfigurationChanged(newConfig: Configuration) = capsule.onConfigurationChanged()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        finished = false
        val controller = controller
        controller.onServiceStarted(this, restartedByAndroid = intent == null)
        intent?.action?.let { action ->
            val event = when (action) {
                ACTION_START -> Event.UserStart
                ACTION_PAUSE -> Event.UserPause
                ACTION_STOP -> Event.UserStop
                else -> null
            }
            controller.record(AppEventType.NOTIFICATION_ACTION, action.substringAfterLast('.'))
            if (event != null) controller.send(event)
            if (action == ACTION_TURN_OFF) controller.updateSettings { it.copy(mode = AutomationMode.OFF) }
        }
        return if (finished) START_NOT_STICKY else START_STICKY
    }

    /**
     * Shows or updates the notification and declares what the service does right now. The microphone
     * type is declared only while the microphone is in use.
     *
     * @return false if Android does not allow it.
     */
    fun showForeground(microphone: Boolean): Boolean {
        val type = foregroundType(microphone)
        val content = notification.status(controller.state, controller.settings)
        if (type == shownType) {
            notification.update(content)
            return true
        }
        return try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(StatusNotification.STATUS_ID, content, type)
            else startForeground(StatusNotification.STATUS_ID, content)
            shownType = type
            true
        } catch (e: SecurityException) {
            Log.w(TAG, "Android refused foreground type $type: ${e.message}")
            false
        } catch (e: IllegalStateException) {
            Log.w(TAG, "Android refused the foreground service: ${e.message}")
            false
        }
    }

    private fun foregroundType(microphone: Boolean): Int {
        if (Build.VERSION.SDK_INT < 29) return 0
        val watching = controller.settings.mode != AutomationMode.OFF
        // From Android 14 the connected device type requires the Bluetooth permission. Somebody who
        // uses only wired headphones should not have to grant it.
        val standby = if (Build.VERSION.SDK_INT >= 34 && !controller.isGranted(Manifest.permission.BLUETOOTH_CONNECT)) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
        }
        if (!microphone || Build.VERSION.SDK_INT < 30) return standby
        return ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE or (if (watching) standby else 0)
    }

    fun finish() {
        if (finished) return
        finished = true
        shownType = null
        controller.onServiceStopped(this)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /** Removing the app from the recent apps closes only its screen; the notification stays in charge. */
    override fun onTaskRemoved(rootIntent: Intent?) = Unit

    override fun onDestroy() {
        capsule.detach()
        controller.onServiceStopped(this)
        super.onDestroy()
    }

    companion object {
        private const val TAG = "SmartAudio"
        const val ACTION_START = "com.softwareanc.action.START"
        const val ACTION_PAUSE = "com.softwareanc.action.PAUSE"
        const val ACTION_STOP = "com.softwareanc.action.STOP"
        const val ACTION_TURN_OFF = "com.softwareanc.action.TURN_OFF"

        fun intent(context: Context, action: String? = null): Intent = Intent(context, SmartAudioService::class.java).setAction(action)
    }
}
