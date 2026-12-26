package com.softwareanc.software_anc

import com.softwareanc.audiocore.dsp.Environment
import com.softwareanc.audiocore.engine.AutomationMode
import com.softwareanc.audiocore.engine.CapsuleMotion
import com.softwareanc.audiocore.engine.CapsuleSettings
import com.softwareanc.audiocore.engine.DeviceKind
import com.softwareanc.audiocore.engine.DeviceProfile
import com.softwareanc.audiocore.engine.DisconnectAction
import com.softwareanc.audiocore.engine.Failure
import com.softwareanc.audiocore.engine.Interruption
import com.softwareanc.audiocore.engine.MicrophoneChoice
import com.softwareanc.audiocore.engine.Phase
import com.softwareanc.audiocore.pipeline.ProcessingConfig
import com.softwareanc.audiocore.pipeline.ProcessingMode
import com.softwareanc.software_anc.bridge.AutomationSetting
import com.softwareanc.software_anc.bridge.DisconnectSetting
import com.softwareanc.software_anc.bridge.EngineFailure
import com.softwareanc.software_anc.bridge.EnginePhase
import com.softwareanc.software_anc.bridge.HeadphoneKind
import com.softwareanc.software_anc.bridge.InterruptionCause
import com.softwareanc.software_anc.bridge.MicrophoneSetting
import com.softwareanc.software_anc.bridge.MotionSetting
import com.softwareanc.software_anc.bridge.NativeEventType
import com.softwareanc.software_anc.bridge.NoiseEnvironment
import com.softwareanc.software_anc.bridge.SoundMode
import com.softwareanc.software_anc.bridge.toApi
import com.softwareanc.software_anc.bridge.toCore
import com.softwareanc.software_anc.service.AppEventType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class MappingTest {
    @Test
    fun `every engine value has a counterpart in the interface and the other way round`() {
        val pairs = listOf(
            Phase.entries to EnginePhase.entries,
            Failure.entries to EngineFailure.entries,
            Interruption.entries to InterruptionCause.entries,
            AutomationMode.entries to AutomationSetting.entries,
            DisconnectAction.entries to DisconnectSetting.entries,
            ProcessingMode.entries to SoundMode.entries,
            DeviceKind.entries to HeadphoneKind.entries,
            MicrophoneChoice.entries to MicrophoneSetting.entries,
            CapsuleMotion.entries to MotionSetting.entries,
            Environment.entries to NoiseEnvironment.entries,
            AppEventType.entries to NativeEventType.entries,
        )
        for ((core, api) in pairs) assertEquals(core.map { it.name }.toSet(), api.map { it.name }.toSet())
    }

    @Test
    fun `settings survive the way to the interface and back`() {
        for (mode in ProcessingMode.entries) {
            val sound = ProcessingConfig.preset(mode).copy(outputGainDb = -2.5f)
            assertEquals(sound, sound.toApi().toCore())
        }
        val device = DeviceProfile("k", DeviceKind.USB, "Name", false, MicrophoneChoice.PHONE, ProcessingConfig(), 7)
        assertEquals(device, device.toApi().toCore())
        assertEquals(CapsuleSettings(), CapsuleSettings().toApi().toCore())
    }

    @Test
    fun `values out of range are refused`() {
        assertThrows(IllegalArgumentException::class.java) { ProcessingConfig().toApi().copy(strength = 1.5).toCore() }
        assertThrows(IllegalArgumentException::class.java) { CapsuleSettings().toApi().copy(opacity = 0.0).toCore() }
    }
}
