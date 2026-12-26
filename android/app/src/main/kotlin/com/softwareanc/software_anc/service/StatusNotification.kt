package com.softwareanc.software_anc.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import com.softwareanc.audiocore.engine.Headphones
import com.softwareanc.audiocore.engine.Phase
import com.softwareanc.audiocore.engine.SmartSettings
import com.softwareanc.audiocore.engine.SmartState
import com.softwareanc.software_anc.MainActivity
import com.softwareanc.software_anc.R

/** Builds the permanent status notification and the one that asks for a tap. */
class StatusNotification(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    init {
        val status = NotificationChannel(CHANNEL_STATUS, context.getString(R.string.channel_status), NotificationManager.IMPORTANCE_LOW)
        status.description = context.getString(R.string.channel_status_detail)
        status.setShowBadge(false)
        val prompts = NotificationChannel(CHANNEL_PROMPTS, context.getString(R.string.channel_prompts), NotificationManager.IMPORTANCE_HIGH)
        prompts.description = context.getString(R.string.channel_prompts_detail)
        manager.createNotificationChannels(listOf(status, prompts))
    }

    fun status(state: SmartState, settings: SmartSettings): Notification {
        val text = StatusText.of(context, state, settings)
        val builder = Notification.Builder(context, CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_status)
            .setColor(context.getColor(R.color.voice))
            .setContentTitle(text.title)
            .setContentText(text.detail)
            .setContentIntent(openApp())
            .setCategory(Notification.CATEGORY_SERVICE)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
        if (Build.VERSION.SDK_INT >= 31) builder.setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
        actionsFor(state.phase).forEach(builder::addAction)
        return builder.build()
    }

    private fun actionsFor(phase: Phase): List<Notification.Action> = when (phase) {
        Phase.PREPARING, Phase.STARTING, Phase.RECOVERING -> listOf(stop())
        Phase.ACTIVE -> listOf(action(R.string.action_pause, SmartAudioService.ACTION_PAUSE), stop())
        Phase.PAUSED, Phase.INTERRUPTED -> listOf(action(R.string.action_resume, SmartAudioService.ACTION_START), stop())
        Phase.DEVICE_DISCONNECTED -> listOf(stop())
        Phase.STANDBY, Phase.OS_RESTRICTED -> listOf(action(R.string.action_start, SmartAudioService.ACTION_START), turnOff())
        else -> listOf(turnOff())
    }

    private fun stop() = action(R.string.action_stop, SmartAudioService.ACTION_STOP)
    private fun turnOff() = action(R.string.action_turn_off, SmartAudioService.ACTION_TURN_OFF)

    private fun action(label: Int, action: String): Notification.Action =
        Notification.Action.Builder(null as Icon?, context.getString(label), command(action)).build()

    private fun command(action: String): PendingIntent = PendingIntent.getForegroundService(
        context, action.hashCode(), SmartAudioService.intent(context, action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun openApp(): PendingIntent = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE,
    )

    fun update(notification: Notification) = manager.notify(STATUS_ID, notification)

    /** Android, or our own rule after a restart of the phone, wants the user to start this session. */
    fun promptStart(headphones: Headphones) {
        val notification = Notification.Builder(context, CHANNEL_PROMPTS)
            .setSmallIcon(R.drawable.ic_status)
            .setColor(context.getColor(R.color.voice))
            .setContentTitle(context.getString(R.string.status_restricted, headphones.name))
            .setContentText(context.getString(R.string.status_restricted_detail))
            .setContentIntent(openApp())
            .setCategory(Notification.CATEGORY_REMINDER)
            .setAutoCancel(true)
            .setTimeoutAfter(PROMPT_TIMEOUT_MS)
            .addAction(action(R.string.action_start, SmartAudioService.ACTION_START))
            .build()
        manager.notify(PROMPT_ID, notification)
    }

    fun cancelPrompt() = manager.cancel(PROMPT_ID)

    companion object {
        const val STATUS_ID = 1
        private const val PROMPT_ID = 2
        private const val CHANNEL_STATUS = "status"
        private const val CHANNEL_PROMPTS = "prompts"
        private const val PROMPT_TIMEOUT_MS = 10 * 60 * 1000L
    }
}
