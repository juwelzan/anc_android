package com.softwareanc.audiocore

import com.softwareanc.audiocore.engine.AudioPort
import com.softwareanc.audiocore.engine.AutomationMode
import com.softwareanc.audiocore.engine.AutomationPolicy
import com.softwareanc.audiocore.engine.DeviceKind
import com.softwareanc.audiocore.engine.DisconnectAction
import com.softwareanc.audiocore.engine.Effect
import com.softwareanc.audiocore.engine.Event
import com.softwareanc.audiocore.engine.Failure
import com.softwareanc.audiocore.engine.Headphones
import com.softwareanc.audiocore.engine.MicrophoneChoice
import com.softwareanc.audiocore.engine.Phase
import com.softwareanc.audiocore.engine.RouteNote
import com.softwareanc.audiocore.engine.RoutePlanner
import com.softwareanc.audiocore.engine.RouteType
import com.softwareanc.audiocore.engine.SmartAudioMachine
import com.softwareanc.audiocore.engine.SmartState
import com.softwareanc.audiocore.engine.Timer
import com.softwareanc.audiocore.engine.Transport
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private val speaker = AudioPort(1, Transport.PHONE_SPEAKER, "Phone", "", true)
private val phoneMic = AudioPort(2, Transport.PHONE_MICROPHONE, "Phone", "", false)
private val jackOut = AudioPort(3, Transport.WIRED_HEADSET, "", "", true)
private val jackMic = AudioPort(4, Transport.WIRED_HEADSET, "", "", false)
private val budsMedia = AudioPort(5, Transport.BLUETOOTH_MEDIA, "Buds", "a1", true)
private val budsCall = AudioPort(6, Transport.BLUETOOTH_CALL, "Buds", "a1", true)
private val budsMic = AudioPort(7, Transport.BLUETOOTH_CALL, "Buds", "a1", false)

private val wired = Headphones.from(listOf(jackOut, jackMic)).single()
private val buds = Headphones.from(listOf(budsMedia, budsCall, budsMic)).single()

class HeadphonesTest {
    @Test
    fun `phone speaker and microphone are not headphones`() {
        assertTrue(Headphones.from(listOf(speaker, phoneMic)).isEmpty())
    }

    @Test
    fun `ports of one Bluetooth headset become one device`() {
        assertEquals(listOf(wired, buds), Headphones.from(listOf(speaker, jackOut, phoneMic, budsMedia, budsCall, jackMic, budsMic)))
        assertTrue(buds.hasMicrophone)
    }

    @Test
    fun `a media-only Bluetooth device has no microphone`() {
        assertFalse(Headphones.from(listOf(budsMedia)).single().hasMicrophone)
    }

    @Test
    fun `an external microphone alone is not a pair of headphones`() {
        assertTrue(Headphones.from(listOf(AudioPort(9, Transport.USB_DEVICE, "Mic", "u", false))).isEmpty())
    }
}

class RoutePlannerTest {
    @Test
    fun `cable uses the headset microphone unless the phone is chosen`() {
        val auto = RoutePlanner.plan(wired, MicrophoneChoice.AUTOMATIC)!!
        assertEquals(RouteType.MEDIA to jackMic, auto.type to auto.input)
        assertNull(RoutePlanner.plan(wired, MicrophoneChoice.PHONE)!!.input)
    }

    @Test
    fun `Bluetooth stays on media quality until its microphone is asked for`() {
        val auto = RoutePlanner.plan(buds, MicrophoneChoice.AUTOMATIC)!!
        assertEquals(Triple(RouteType.MEDIA, budsMedia, 48_000), Triple(auto.type, auto.output, auto.sampleRate))
        val headset = RoutePlanner.plan(buds, MicrophoneChoice.HEADSET)!!
        assertEquals(Triple(RouteType.CALL, budsCall, 16_000), Triple(headset.type, headset.output, headset.sampleRate))
        assertEquals(RouteNote.CALL_QUALITY_ONLY, headset.note)
    }

    @Test
    fun `asking a media-only device for its microphone falls back and says so`() {
        val plan = RoutePlanner.plan(Headphones.from(listOf(budsMedia)).single(), MicrophoneChoice.HEADSET)!!
        assertEquals(RouteType.MEDIA to RouteNote.HEADSET_HAS_NO_MICROPHONE, plan.type to plan.note)
    }

    @Test
    fun `a call-only headset uses the call link`() {
        assertEquals(RouteType.CALL, RoutePlanner.plan(Headphones.from(listOf(budsCall)).single(), MicrophoneChoice.AUTOMATIC)!!.type)
    }
}

class SmartAudioMachineTest {
    private val auto = AutomationPolicy(AutomationMode.SMART, autoStart = DeviceKind.entries.toSet())

    private class Run(var state: SmartState) {
        val effects = mutableListOf<Effect>()

        fun send(vararg events: Event): Run {
            for (event in events) {
                val transition = SmartAudioMachine.reduce(state, event)
                state = transition.state
                effects += transition.effects
            }
            return this
        }

        val opened get() = effects.filterIsInstance<Effect.Open>().map { it.headphones.key }
    }

    private fun start(policy: AutomationPolicy = auto, granted: Boolean = true, armed: Boolean = true) = Run(SmartState()).send(
        Event.PolicyChanged(policy), Event.PermissionChanged(granted),
    ).also { if (armed) it.send(Event.AppOpened) }

    private fun Run.connect(vararg devices: Headphones) =
        send(Event.HeadphonesChanged(devices.toList()), Event.TimerFired(Timer.SETTLE))

    private fun Run.run() = send(Event.EngineOpening, Event.EngineStarted)

    @Test
    fun `rule 1 and 2, connecting starts processing when auto start is on`() {
        for ((device, phase) in listOf(wired to Phase.HEADPHONE_DETECTED, buds to Phase.BLUETOOTH_DETECTED)) {
            val run = start()
            assertEquals(Phase.MONITORING, run.state.phase)
            run.send(Event.HeadphonesChanged(listOf(device)))
            assertEquals(phase, run.state.phase)
            assertTrue(run.opened.isEmpty(), "opened before the device list settled")
            run.send(Event.TimerFired(Timer.SETTLE))
            assertEquals(Phase.PREPARING, run.state.phase)
            run.send(Event.EngineOpening)
            assertEquals(Phase.STARTING, run.state.phase)
            run.send(Event.EngineStarted)
            assertEquals(Phase.ACTIVE to listOf(device.key), run.state.phase to run.opened)
        }
    }

    @Test
    fun `Bluetooth waits again while further ports appear`() {
        val run = start().send(Event.HeadphonesChanged(Headphones.from(listOf(budsMedia))))
        run.send(Event.HeadphonesChanged(listOf(buds)))
        assertEquals(Phase.BLUETOOTH_DETECTED to buds, run.state.phase to run.state.device)
        assertEquals(2, run.effects.count { it is Effect.StartTimer && it.timer == Timer.SETTLE })
    }

    @Test
    fun `rule 3 and 4, disconnecting stops or pauses as configured`() {
        val stop = start().connect(wired).run().send(Event.HeadphonesChanged(emptyList()))
        assertEquals(Phase.MONITORING, stop.state.phase)
        assertTrue(Effect.Close in stop.effects)

        val pause = start(auto.copy(onDisconnect = DisconnectAction.PAUSE)).connect(buds).run().send(Event.HeadphonesChanged(emptyList()))
        assertEquals(Phase.DEVICE_DISCONNECTED, pause.state.phase)
        assertFalse(pause.state.usesMicrophone)
        pause.connect(buds).run()
        assertEquals(Phase.ACTIVE, pause.state.phase)
    }

    @Test
    fun `a paused session resumes on its own headphones even without auto start`() {
        val manual = AutomationPolicy(AutomationMode.SMART, autoStart = emptySet(), onDisconnect = DisconnectAction.PAUSE)
        val run = start(manual).connect(buds).send(Event.UserStart).run()
        run.send(Event.HeadphonesChanged(emptyList())).connect(buds)
        assertEquals(Phase.PREPARING, run.state.phase)
        val expired = start(manual).connect(buds).send(Event.UserStart).run()
        expired.send(Event.HeadphonesChanged(emptyList()), Event.TimerFired(Timer.HOLD)).connect(buds)
        assertEquals(Phase.STANDBY, expired.state.phase)
    }

    @Test
    fun `rule 5, another device takes over only if it may start by itself`() {
        val switched = start().connect(wired).run().send(Event.HeadphonesChanged(listOf(wired, buds)))
        assertEquals(listOf(wired.key, buds.key), switched.opened)
        val stays = start(auto.copy(autoStart = setOf(DeviceKind.WIRED))).connect(wired).run().send(Event.HeadphonesChanged(listOf(wired, buds)))
        assertEquals(Phase.ACTIVE to wired, stays.state.phase to stays.state.device)
        val back = switched.run().send(Event.HeadphonesChanged(listOf(wired)))
        assertEquals(listOf(wired.key, buds.key, wired.key), back.opened)
    }

    @Test
    fun `rule 6, a silenced microphone interrupts and comes back`() {
        val run = start().connect(wired).run().send(Event.MicrophoneSilenced(true))
        assertEquals(Phase.INTERRUPTED, run.state.phase)
        run.send(Event.MicrophoneSilenced(false))
        assertEquals(Phase.ACTIVE, run.state.phase)
        assertEquals(1, run.opened.size)
    }

    @Test
    fun `rule 7, a call interrupts and a music app pauses`() {
        val call = start().connect(wired).run().send(Event.FocusLost(temporary = true))
        assertEquals(Phase.INTERRUPTED, call.state.phase)
        assertFalse(call.state.usesMicrophone)
        assertEquals(Phase.PREPARING, call.send(Event.FocusRegained).state.phase)

        val music = start().connect(wired).run().send(Event.FocusLost(temporary = false), Event.FocusRegained)
        assertEquals(Phase.PAUSED, music.state.phase)
        assertEquals(Phase.PREPARING, music.send(Event.UserStart).state.phase)
    }

    @Test
    fun `rule 8 and 9, nothing starts by itself without auto start or smart mode`() {
        for (policy in listOf(auto.copy(autoStart = emptySet()), auto.copy(mode = AutomationMode.OFF), auto.copy(mode = AutomationMode.MANUAL), auto.copy(deviceOverrides = mapOf(wired.key to false)))) {
            val run = start(policy).connect(wired)
            assertTrue(run.opened.isEmpty(), "$policy")
            assertEquals(if (policy.mode == AutomationMode.OFF) Phase.DISABLED else Phase.STANDBY, run.state.phase)
            assertEquals(Phase.PREPARING, run.send(Event.UserStart).state.phase)
        }
    }

    @Test
    fun `rule 10, gives up after three attempts and explains`() {
        val run = start().connect(wired)
        repeat(SmartAudioMachine.MAX_ATTEMPTS) {
            run.send(Event.EngineFailed(Failure.MICROPHONE_UNAVAILABLE))
            assertEquals(Phase.RECOVERING, run.state.phase)
            run.send(Event.TimerFired(Timer.RETRY))
        }
        run.send(Event.EngineFailed(Failure.MICROPHONE_UNAVAILABLE))
        assertEquals(Phase.ERROR to Failure.MICROPHONE_UNAVAILABLE, run.state.phase to run.state.failure)
        assertEquals(listOf(500L, 1000L, 2000L), run.effects.filterIsInstance<Effect.StartTimer>().filter { it.timer == Timer.RETRY }.map { it.millis })
        val unsupported = start().connect(wired).send(Event.EngineFailed(Failure.UNSUPPORTED_DEVICE))
        assertEquals(Phase.ERROR, unsupported.state.phase)
    }

    @Test
    fun `an engine that starts and dies at once does not loop for ever`() {
        val run = start().connect(wired)
        repeat(10) { run.run().send(Event.EngineFailed(Failure.STREAM_LOST), Event.TimerFired(Timer.RETRY)) }
        assertEquals(Phase.ERROR, run.state.phase)
        val stable = start().connect(wired).run().send(Event.EngineFailed(Failure.STREAM_LOST), Event.TimerFired(Timer.RETRY)).run()
        assertEquals(0, stable.send(Event.TimerFired(Timer.STABLE)).state.attempts)
    }

    @Test
    fun `after a reboot the microphone waits for a tap`() {
        val run = start(armed = false).connect(wired)
        assertEquals(Phase.OS_RESTRICTED, run.state.phase)
        assertTrue(run.opened.isEmpty())
        assertTrue(run.effects.any { it is Effect.PromptStart })
        assertEquals(Phase.PREPARING, run.send(Event.UserStart).state.phase)
    }

    @Test
    fun `asks for a tap when Android blocks the microphone`() {
        val run = start().connect(wired).send(Event.EngineFailed(Failure.BLOCKED_BY_ANDROID))
        assertEquals(Phase.OS_RESTRICTED, run.state.phase)
        assertNotNull(run.effects.filterIsInstance<Effect.PromptStart>().singleOrNull())
    }

    @Test
    fun `missing or revoked permission keeps the microphone closed`() {
        val without = start(granted = false).connect(wired)
        assertEquals(Phase.PERMISSION_REQUIRED, without.state.phase)
        without.send(Event.UserStart)
        assertTrue(without.opened.isEmpty())
        val revoked = start().connect(wired).run().send(Event.PermissionChanged(false))
        assertEquals(Phase.PERMISSION_REQUIRED, revoked.state.phase)
        assertTrue(Effect.Close in revoked.effects)
    }

    @Test
    fun `starting without headphones is refused instead of using the speaker`() {
        val run = start().send(Event.UserStart)
        assertEquals(Phase.ERROR to Failure.NO_HEADPHONES, run.state.phase to run.state.failure)
        assertEquals(Phase.HEADPHONE_DETECTED, run.send(Event.HeadphonesChanged(listOf(wired))).state.phase)
    }

    @Test
    fun `stop stays stopped until the headphones are connected again`() {
        val run = start().connect(wired).run().send(Event.UserStop)
        assertEquals(Phase.STANDBY, run.state.phase)
        run.connect(wired)
        assertEquals(Phase.STANDBY, run.state.phase)
        run.connect().connect(wired)
        assertEquals(Phase.PREPARING, run.state.phase)
    }

    @Test
    fun `headphones that were already connected at start-up do not open the microphone`() {
        val run = Run(SmartState()).send(Event.PolicyChanged(auto), Event.PermissionChanged(true), Event.AppOpened)
        run.send(Event.HeadphonesFound(listOf(wired)), Event.HeadphonesChanged(listOf(wired)), Event.TimerFired(Timer.SETTLE))
        assertEquals(Phase.STANDBY, run.state.phase)
        assertTrue(run.opened.isEmpty())
    }

    @Test
    fun `an interrupted session comes back after Android restarted the app`() {
        fun restarted(armed: Boolean, found: List<Headphones>) = start(auto.copy(mode = AutomationMode.MANUAL), armed = armed)
            .send(Event.HeadphonesFound(found), Event.Recovered(buds.key), Event.TimerFired(Timer.SETTLE))
        assertEquals(Phase.PREPARING, restarted(armed = true, listOf(buds)).state.phase)
        assertEquals(Phase.OS_RESTRICTED, restarted(armed = false, listOf(buds)).state.phase)
        assertEquals(Phase.STANDBY, restarted(armed = true, listOf(wired)).state.phase)
    }

    /** Whatever happens in whatever order, there is never a second session. */
    @Test
    fun `random event sequences never open the microphone twice or without consent`() {
        val policies = listOf(auto, auto.copy(onDisconnect = DisconnectAction.PAUSE), auto.copy(autoStart = emptySet()), auto.copy(mode = AutomationMode.OFF), auto.copy(mode = AutomationMode.MANUAL))
        val lists = listOf(emptyList(), listOf(wired), listOf(buds), listOf(wired, buds), Headphones.from(listOf(budsMedia)))
        repeat(3000) { seed ->
            val random = Random(seed)
            var state = SmartState()
            var open = false
            repeat(80) {
                val event = when (random.nextInt(16)) {
                    0 -> Event.AppOpened
                    1 -> Event.PermissionChanged(random.nextInt(5) > 0)
                    2 -> Event.PolicyChanged(policies.random(random))
                    3, 4 -> Event.HeadphonesChanged(lists.random(random))
                    5 -> Event.UserStart
                    6 -> if (random.nextBoolean()) Event.UserPause else Event.UserStop
                    7 -> Event.EngineOpening
                    8 -> Event.EngineStarted
                    9 -> Event.EngineFailed(Failure.entries.random(random))
                    10 -> Event.FocusLost(random.nextBoolean())
                    11 -> Event.FocusRegained
                    12 -> if (state.phase == Phase.STANDBY) Event.Recovered(listOf(wired, buds).random(random).key) else Event.UserStart
                    13 -> Event.RouteChoiceChanged
                    14 -> Event.MicrophoneSilenced(random.nextBoolean())
                    else -> Event.TimerFired(Timer.entries.random(random))
                }
                val before = state
                val transition = SmartAudioMachine.reduce(state, event)
                state = transition.state
                for (effect in transition.effects) when (effect) {
                    is Effect.Open -> {
                        assertFalse(open, "seed $seed: second session opened by $event in ${before.phase}")
                        assertTrue(state.permissionGranted && state.armed, "seed $seed: opened without consent by $event")
                        assertTrue(effect.headphones in state.connected, "seed $seed: opened a missing device")
                        open = true
                    }
                    Effect.Close -> open = false
                    else -> Unit
                }
                assertEquals(state.usesMicrophone, open, "seed $seed: $event moved ${before.phase} to ${state.phase}, microphone open: $open")
            }
        }
    }
}
