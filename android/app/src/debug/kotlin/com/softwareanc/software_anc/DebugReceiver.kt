package com.softwareanc.software_anc

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.softwareanc.audiocore.engine.AudioPort
import com.softwareanc.audiocore.engine.AutomationMode
import com.softwareanc.audiocore.engine.Event
import com.softwareanc.audiocore.engine.Transport

/**
 * Lets test scripts drive the debug build over adb, with stand-ins for real headphones. The sound of
 * a session on simulated headphones stays muted. Not part of release builds.
 *
 * `adb shell am broadcast -n com.softwareanc.software_anc/.DebugReceiver --es do connect-wired`
 */
class DebugReceiver : BroadcastReceiver() {
    private val wired = AudioPort(-1, Transport.WIRED_HEADPHONES, "Test cable", "", true)
    private val media = AudioPort(-2, Transport.BLUETOOTH_MEDIA, "Test buds", "test", true)

    override fun onReceive(context: Context, intent: Intent) {
        val controller = context.controller
        when (val command = intent.getStringExtra("do")) {
            "connect-wired" -> controller.devices.simulated = listOf(wired)
            "connect-bluetooth" -> controller.devices.simulated = listOf(media)
            "connect-both" -> controller.devices.simulated = listOf(wired, media)
            "disconnect" -> controller.devices.simulated = emptyList()
            "start" -> controller.send(Event.UserStart)
            "pause" -> controller.send(Event.UserPause)
            "stop" -> controller.send(Event.UserStop)
            "off", "manual", "smart" -> controller.updateSettings { it.copy(mode = AutomationMode.valueOf(command.uppercase())) }
            "onboarded" -> controller.store.onboardingDone = true
            "watch" -> controller.engine.setViewing(DebugReceiver::class, true)
            "unwatch" -> controller.engine.setViewing(DebugReceiver::class, false)
        }
        val live = controller.engine.live
        Log.i("DebugReceiver", "phase=${controller.state.phase} armed=${controller.state.armed} failure=${controller.state.failure} " +
            "device=${controller.state.device?.kind} ports=${controller.devices.ports().joinToString { "${it.transport}${if (it.isOutput) ">" else "<"}" }}")
        if (live != null) Log.i("DebugReceiver", "in=${live.inputName} out=${live.outputName} rate=${live.sampleRate} fast=${live.lowLatencyOutput} " +
            "muted=${live.muted} latency=${live.latencyMs} buffer=${live.bufferMs} underruns=${live.underruns} dropped=${live.droppedBlocks} " +
            "cpu=${live.processingMeanMicros}/${live.processingP99Micros}/${live.processingMaxMicros} of ${live.blockMicros} us " +
            "input=${live.inputDb} noise=${live.noiseDb} output=${live.outputDb} env=${live.environment} seq=${live.sequence}")
    }
}
