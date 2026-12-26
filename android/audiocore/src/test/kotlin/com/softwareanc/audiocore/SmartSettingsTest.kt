package com.softwareanc.audiocore

import com.softwareanc.audiocore.engine.AutomationMode
import com.softwareanc.audiocore.engine.CapsuleMotion
import com.softwareanc.audiocore.engine.CapsuleSettings
import com.softwareanc.audiocore.engine.DeviceKind
import com.softwareanc.audiocore.engine.DeviceProfile
import com.softwareanc.audiocore.engine.DisconnectAction
import com.softwareanc.audiocore.engine.Headphones
import com.softwareanc.audiocore.engine.MicrophoneChoice
import com.softwareanc.audiocore.engine.SettingsCodec
import com.softwareanc.audiocore.engine.SmartSettings
import com.softwareanc.audiocore.pipeline.ProcessingConfig
import com.softwareanc.audiocore.pipeline.ProcessingMode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SmartSettingsTest {
    private val buds = Headphones("bluetooth:a1", DeviceKind.BLUETOOTH, "Buds", null, null, null)
    private val strong = ProcessingConfig.preset(ProcessingMode.STRONG)
    private val natural = ProcessingConfig.preset(ProcessingMode.NATURAL)
    private val device = DeviceProfile(buds.key, buds.kind, "Buds", autoStart = true, MicrophoneChoice.HEADSET, strong, 42)

    @Test
    fun `settings survive storage`() {
        val settings = SmartSettings(
            AutomationMode.SMART, DisconnectAction.PAUSE, natural.copy(mode = ProcessingMode.CUSTOM, outputGainDb = -3.5f),
            SmartSettings.DEFAULT_KINDS.mapValues { it.value.copy(sound = strong) }, mapOf(device.key to device),
            CapsuleSettings(true, false, 0, true, CapsuleMotion.REDUCED, 0.7f),
        )
        assertEquals(settings, SettingsCodec.decode(SettingsCodec.encode(settings)))
        assertEquals(SmartSettings(), SettingsCodec.decode(emptyMap()))
    }

    @Test
    fun `damaged values fall back one by one`() {
        val stored = SettingsCodec.encode(SmartSettings(AutomationMode.SMART, devices = mapOf(device.key to device))) + mapOf(
            "sound.strength" to "7", "sound.highPassHz" to "NaN", "onDisconnect" to "EXPLODE",
            "device.0.sound.strength" to "", "device.0.autoStart" to "maybe", "capsule.opacity" to "0",
        )
        val settings = SettingsCodec.decode(stored)
        assertEquals(AutomationMode.SMART, settings.mode)
        assertEquals(DisconnectAction.STOP, settings.onDisconnect)
        assertEquals(ProcessingConfig(), settings.sound)
        assertEquals(device.copy(autoStart = null), settings.devices.getValue(device.key))
        assertEquals(CapsuleSettings().opacity, settings.capsule.opacity)
    }

    @Test
    fun `device settings win over kind settings, which win over the main ones`() {
        val main = SmartSettings()
        assertEquals(main.sound, main.soundFor(buds))
        val kind = main.copy(kinds = main.kinds.mapValues { it.value.copy(sound = natural, microphone = MicrophoneChoice.PHONE) })
        assertEquals(natural to MicrophoneChoice.PHONE, kind.soundFor(buds) to kind.microphoneFor(buds))
        val own = kind.withDevice(device)
        assertEquals(strong to MicrophoneChoice.HEADSET, own.soundFor(buds) to own.microphoneFor(buds))
        assertTrue(own.copy(mode = AutomationMode.SMART).policy.startsAutomatically(buds))
        assertFalse(own.copy(mode = AutomationMode.MANUAL).policy.startsAutomatically(buds))
    }

    @Test
    fun `a changed sound is stored where the current one came from`() {
        val changed = natural.copy(strength = 0.1f)
        assertEquals(changed, SmartSettings().withSound(buds, changed).sound)
        val own = SmartSettings().withDevice(device).withSound(buds, changed)
        assertEquals(changed to ProcessingConfig(), own.soundFor(buds) to own.sound)
    }

    @Test
    fun `remembers a limited number of devices and keeps their choices`() {
        var settings = SmartSettings().withDevice(device)
        for (i in 0 until 40) settings = settings.remembering(buds.copy(key = "usb:$i", kind = DeviceKind.USB), now = 100L + i)
        settings = settings.remembering(buds.copy(name = "Renamed"), now = 200)
        assertEquals(SmartSettings.MAX_DEVICES, settings.devices.size)
        assertTrue("usb:39" in settings.devices && "usb:0" !in settings.devices)
        assertEquals("Renamed", settings.devices.getValue(buds.key).name)
    }
}
