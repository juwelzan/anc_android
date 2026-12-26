package com.softwareanc.software_anc.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Build
import android.os.SystemClock
import androidx.annotation.RequiresApi
import com.softwareanc.audiocore.engine.AudioPort

/**
 * The two-way Bluetooth link used for calls, the only way to hear through a Bluetooth microphone.
 *
 * Used from the audio control thread, because connecting takes up to several seconds.
 */
class CallLink(private val context: Context, private val devices: DeviceMonitor) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private var previousMode: Int? = null

    /** Returns true once Android confirms that the link carries sound. */
    fun connect(output: AudioPort, isWanted: () -> Boolean): Boolean {
        previousMode = audio.mode
        audio.mode = AudioManager.MODE_IN_COMMUNICATION
        return if (Build.VERSION.SDK_INT >= 31) connectDevice(output, isWanted) else connectSco(isWanted)
    }

    @RequiresApi(31)
    private fun connectDevice(output: AudioPort, isWanted: () -> Boolean): Boolean {
        val device = audio.availableCommunicationDevices.firstOrNull { it.id == output.id }
            ?: audio.availableCommunicationDevices.firstOrNull { devices.describe(it).let { port -> port.transport == output.transport && port.identity == output.identity } }
            ?: return false
        if (!audio.setCommunicationDevice(device)) return false
        return waitUntil(isWanted) { audio.communicationDevice?.id == device.id }
    }

    @Suppress("DEPRECATION")
    private fun connectSco(isWanted: () -> Boolean): Boolean {
        var connected = false
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                connected = intent.getIntExtra(AudioManager.EXTRA_SCO_AUDIO_STATE, -1) == AudioManager.SCO_AUDIO_STATE_CONNECTED
            }
        }
        context.registerReceiver(receiver, IntentFilter(AudioManager.ACTION_SCO_AUDIO_STATE_UPDATED))
        try {
            audio.startBluetoothSco()
            audio.isBluetoothScoOn = true
            return waitUntil(isWanted) { connected }
        } finally {
            context.unregisterReceiver(receiver)
        }
    }

    private inline fun waitUntil(isWanted: () -> Boolean, condition: () -> Boolean): Boolean {
        val deadline = SystemClock.elapsedRealtime() + CONNECT_TIMEOUT_MS
        while (isWanted() && SystemClock.elapsedRealtime() < deadline) {
            if (condition()) return true
            SystemClock.sleep(50)
        }
        return false
    }

    @Suppress("DEPRECATION")
    fun disconnect() {
        val mode = previousMode ?: return
        previousMode = null
        if (Build.VERSION.SDK_INT >= 31) {
            audio.clearCommunicationDevice()
        } else {
            audio.isBluetoothScoOn = false
            audio.stopBluetoothSco()
        }
        audio.mode = mode
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 6000L
    }
}
