package com.softwareanc.software_anc.audio

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.softwareanc.audiocore.engine.AudioPort
import com.softwareanc.audiocore.engine.Headphones
import com.softwareanc.audiocore.engine.Transport
import java.security.MessageDigest

/**
 * Reports which headphones are connected.
 *
 * [AudioDeviceCallback] covers cable, USB, Bluetooth and LE Audio alike and reports what Android can
 * actually play through, which a Bluetooth connection broadcast does not. It is event driven, so
 * waiting costs no battery.
 */
class DeviceMonitor(context: Context, private val salt: String, private val onChanged: (List<Headphones>) -> Unit) {
    private val audio = context.getSystemService(AudioManager::class.java)

    /** Stand-ins for real hardware. Set only by the debug build's test receiver. */
    var simulated: List<AudioPort> = emptyList()
        set(value) {
            field = value
            report()
        }

    private val callback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>) = report()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>) = report()
    }

    fun start() = audio.registerAudioDeviceCallback(callback, Handler(Looper.getMainLooper()))

    private fun report() = onChanged(connected())

    fun connected(): List<Headphones> = Headphones.from(ports())

    fun ports(): List<AudioPort> = audio.getDevices(AudioManager.GET_DEVICES_ALL).map(::describe) + simulated

    fun find(port: AudioPort): AudioDeviceInfo? =
        audio.getDevices(AudioManager.GET_DEVICES_ALL).firstOrNull { it.id == port.id }

    fun describe(device: AudioDeviceInfo): AudioPort {
        val transport = transportOf(device.type)
        val address = if (Build.VERSION.SDK_INT >= 28 && transport in ADDRESSABLE) device.address else ""
        // Android reports the phone's own model name for the analog jack.
        val name = if (transport in NAMELESS) "" else device.productName?.toString().orEmpty().trim()
        // Without the Bluetooth permission Android hides all but the end of the address. Using only
        // the end keeps a device recognisable when the permission is granted or withdrawn.
        return AudioPort(device.id, transport, name, if (address.isBlank()) "" else anonymize(address.takeLast(5)), device.isSink)
    }

    private fun anonymize(address: String): String =
        MessageDigest.getInstance("SHA-256").digest((salt + address).toByteArray()).take(8).joinToString("") { "%02x".format(it) }

    companion object {
        private val ADDRESSABLE = setOf(Transport.BLUETOOTH_MEDIA, Transport.BLUETOOTH_CALL, Transport.BLE_HEADSET, Transport.HEARING_AID)
        private val NAMELESS = setOf(Transport.WIRED_HEADSET, Transport.WIRED_HEADPHONES)

        fun transportOf(type: Int): Transport = when (type) {
            AudioDeviceInfo.TYPE_WIRED_HEADSET -> Transport.WIRED_HEADSET
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES -> Transport.WIRED_HEADPHONES
            AudioDeviceInfo.TYPE_USB_HEADSET -> Transport.USB_HEADSET
            AudioDeviceInfo.TYPE_USB_DEVICE -> Transport.USB_DEVICE
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> Transport.BLUETOOTH_MEDIA
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO -> Transport.BLUETOOTH_CALL
            AudioDeviceInfo.TYPE_BLE_HEADSET -> Transport.BLE_HEADSET
            AudioDeviceInfo.TYPE_HEARING_AID -> Transport.HEARING_AID
            AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, AudioDeviceInfo.TYPE_BUILTIN_SPEAKER_SAFE -> Transport.PHONE_SPEAKER
            AudioDeviceInfo.TYPE_BUILTIN_EARPIECE -> Transport.PHONE_EARPIECE
            AudioDeviceInfo.TYPE_BUILTIN_MIC -> Transport.PHONE_MICROPHONE
            else -> Transport.OTHER
        }
    }
}
