package com.softwareanc.audiocore.engine

/** Everything the app can be doing. Exactly one phase holds at any time, for the whole app. */
public enum class Phase {
    /** Nothing runs in the background. The user can still start by hand from the app. */
    DISABLED,

    /** The microphone permission is missing. */
    PERMISSION_REQUIRED,

    /** Ready: headphones are connected, but processing is not running. */
    STANDBY,

    /** Waiting for headphones. The microphone is closed. */
    MONITORING,

    /** Wired or USB headphones just appeared; waiting for Android to finish listing their ports. */
    HEADPHONE_DETECTED,

    /** The same for Bluetooth, whose profiles connect one after the other. */
    BLUETOOTH_DETECTED,

    /** Getting audio focus and the route. A Bluetooth call link can take seconds. */
    PREPARING,

    /** Opening microphone and output. */
    STARTING,
    ACTIVE,

    /** Paused by the user. The microphone is closed. */
    PAUSED,

    /** The headphones went away and the session waits for them. The microphone is closed. */
    DEVICE_DISCONNECTED,

    /** A call or another app took the audio. */
    INTERRUPTED,

    /** Waiting for the next attempt after a failure. */
    RECOVERING,
    ERROR,

    /** Android, or our own rule after a reboot, wants a tap before the microphone may open. */
    OS_RESTRICTED,
}

public enum class Failure(public val canRetry: Boolean) {
    NO_HEADPHONES(false),
    UNSUPPORTED_DEVICE(false),
    MICROPHONE_UNAVAILABLE(true),
    OUTPUT_UNAVAILABLE(true),
    CALL_LINK_FAILED(true),
    STREAM_LOST(true),
    AUDIO_FOCUS_DENIED(false),
    BLOCKED_BY_ANDROID(false),
    PERMISSION_MISSING(false),
    INTERNAL(false),
}

public enum class Interruption { AUDIO_FOCUS, MICROPHONE_IN_USE }

public enum class DisconnectAction { STOP, PAUSE }

public enum class AutomationMode {
    /** Runs only while the user keeps a session going. */
    OFF,

    /** Stays ready in the background, but only the user starts processing. */
    MANUAL,

    /** Stays ready and starts processing when chosen headphones connect. */
    SMART,
}

/** The user's automation settings. */
public data class AutomationPolicy(
    val mode: AutomationMode = AutomationMode.OFF,
    val autoStart: Set<DeviceKind> = setOf(DeviceKind.WIRED, DeviceKind.USB),
    val onDisconnect: DisconnectAction = DisconnectAction.STOP,
    /** Per-device exceptions to [autoStart], by [Headphones.key]. */
    val deviceOverrides: Map<String, Boolean> = emptyMap(),
) {
    public fun startsAutomatically(headphones: Headphones): Boolean =
        mode == AutomationMode.SMART && (deviceOverrides[headphones.key] ?: (headphones.kind in autoStart))
}

public sealed interface Event {
    /** The user opened the app. */
    public data object AppOpened : Event
    public data class PermissionChanged(val granted: Boolean) : Event
    public data class PolicyChanged(val policy: AutomationPolicy) : Event

    /** The list at start-up. Headphones that were already there never start a session. */
    public data class HeadphonesFound(val connected: List<Headphones>) : Event

    /** Android restarted the app after ending it in the middle of a session with [key]. */
    public data class Recovered(val key: String) : Event
    public data class HeadphonesChanged(val connected: List<Headphones>) : Event

    /** The user chose another microphone for the current headphones. */
    public data object RouteChoiceChanged : Event
    public data object UserStart : Event
    public data object UserPause : Event
    public data object UserStop : Event

    /** Focus and route are ready, streams are being opened. */
    public data object EngineOpening : Event
    public data object EngineStarted : Event
    public data class EngineFailed(val failure: Failure) : Event
    public data class FocusLost(val temporary: Boolean) : Event
    public data object FocusRegained : Event

    /** Android silences our microphone while an app with higher priority uses it. */
    public data class MicrophoneSilenced(val silenced: Boolean) : Event
    public data class TimerFired(val timer: Timer) : Event
}

public enum class Timer {
    /** The device list has been unchanged for a moment. */
    SETTLE,
    RETRY,

    /** A session waited long enough for its headphones to come back. */
    HOLD,

    /** The engine ran long enough to forget earlier failures. */
    STABLE,
}

/** Work for the Android side. The machine itself never touches audio. */
public sealed interface Effect {
    public data class Open(val headphones: Headphones) : Effect

    /** Closes microphone and output and restores routing. */
    public data object Close : Effect
    public data class StartTimer(val timer: Timer, val millis: Long) : Effect
    public data class CancelTimer(val timer: Timer) : Effect
    public data class AnnounceConnected(val headphones: Headphones) : Effect
    public data class AnnounceDisconnected(val headphones: Headphones) : Effect

    /** Asks the user for the one tap that is needed to start. */
    public data class PromptStart(val headphones: Headphones) : Effect
}

public data class SmartState(
    val phase: Phase = Phase.DISABLED,
    val policy: AutomationPolicy = AutomationPolicy(),
    val permissionGranted: Boolean = false,
    val connected: List<Headphones> = emptyList(),
    /** Headphones of the current session, or the ones just detected. */
    val device: Headphones? = null,
    val failure: Failure? = null,
    val interruption: Interruption? = null,
    val attempts: Int = 0,
    /**
     * The user has opened the app or used one of its controls since the phone was started. Until
     * then the microphone is never opened automatically, even where Android would allow it.
     */
    val armed: Boolean = false,
    /** Set when paused headphones came back, so the session resumes even without auto start. */
    val resumeKey: String? = null,
) {
    /** True while a session exists, whether or not sound is flowing at this moment. */
    val inSession: Boolean get() = phase in SESSION

    /** True while the microphone is, or is about to be, open. */
    val usesMicrophone: Boolean
        get() = phase == Phase.PREPARING || phase == Phase.STARTING || phase == Phase.ACTIVE ||
            (phase == Phase.INTERRUPTED && interruption == Interruption.MICROPHONE_IN_USE)

    private companion object {
        val SESSION = setOf(Phase.PREPARING, Phase.STARTING, Phase.ACTIVE, Phase.PAUSED, Phase.INTERRUPTED, Phase.RECOVERING)
    }
}

public data class Transition(val state: SmartState, val effects: List<Effect> = emptyList())

/**
 * The single place that decides when audio processing starts and stops.
 *
 * A pure function from state and event to new state and effects. Nothing else in the app may open
 * the microphone, which is what rules out duplicate sessions.
 */
public object SmartAudioMachine {
    public const val MAX_ATTEMPTS: Int = 3
    public const val CABLE_SETTLE_MS: Long = 300
    public const val BLUETOOTH_SETTLE_MS: Long = 1500
    public const val HOLD_MS: Long = 10 * 60 * 1000L
    public const val STABLE_MS: Long = 10_000
    private const val FIRST_RETRY_MS = 500L

    public fun reduce(state: SmartState, event: Event): Transition = when (event) {
        Event.AppOpened -> Transition(state.copy(armed = true))
        is Event.PermissionChanged -> permissionChanged(state, event.granted)
        is Event.PolicyChanged -> {
            val next = state.copy(policy = event.policy)
            Transition(if (next.phase in IDLE) idle(next) else next)
        }
        is Event.HeadphonesFound -> Transition(idle(state.copy(connected = event.connected)))
        is Event.Recovered -> {
            val device = state.connected.firstOrNull { it.key == event.key }
            if (device == null || state.phase !in IDLE) Transition(state) else detected(state, device, resuming = true)
        }
        is Event.HeadphonesChanged -> headphonesChanged(state, event.connected)
        Event.RouteChoiceChanged -> if (state.phase in RUNNING) {
            begin(state, state.device).let { it.copy(effects = listOf(Effect.Close) + it.effects) }
        } else Transition(state)
        Event.UserStart -> userStart(state.copy(armed = true))
        Event.UserPause -> if (state.inSession && state.phase != Phase.PAUSED) {
            close(state.copy(phase = Phase.PAUSED, interruption = null, armed = true))
        } else Transition(state)
        Event.UserStop -> close(idle(state.copy(armed = true)))
        Event.EngineOpening -> Transition(if (state.phase == Phase.PREPARING) state.copy(phase = Phase.STARTING) else state)
        Event.EngineStarted -> if (state.phase == Phase.STARTING || state.phase == Phase.PREPARING) {
            Transition(state.copy(phase = Phase.ACTIVE, failure = null), listOf(Effect.StartTimer(Timer.STABLE, STABLE_MS)))
        } else Transition(state)
        is Event.EngineFailed -> if (state.usesMicrophone) engineFailed(state, event.failure) else Transition(state)
        is Event.FocusLost -> focusLost(state, event.temporary)
        Event.FocusRegained -> if (state.phase == Phase.INTERRUPTED && state.interruption == Interruption.AUDIO_FOCUS) {
            begin(state, state.device)
        } else Transition(state)
        is Event.MicrophoneSilenced -> microphoneSilenced(state, event.silenced)
        is Event.TimerFired -> timerFired(state, event.timer)
    }

    private fun permissionChanged(state: SmartState, granted: Boolean): Transition {
        val next = state.copy(permissionGranted = granted)
        return when {
            !granted && state.inSession -> close(next.copy(phase = Phase.PERMISSION_REQUIRED, device = null, interruption = null))
            state.phase in IDLE -> Transition(idle(next))
            else -> Transition(next)
        }
    }

    private fun userStart(state: SmartState): Transition = when {
        state.usesMicrophone -> Transition(state)
        !state.permissionGranted -> Transition(state.copy(phase = Phase.PERMISSION_REQUIRED))
        else -> {
            val device = state.connected.firstOrNull { it.key == state.device?.key } ?: state.connected.lastOrNull()
            if (device == null) Transition(state.copy(phase = Phase.ERROR, failure = Failure.NO_HEADPHONES, device = null))
            else begin(state.copy(attempts = 0), device)
        }
    }

    private fun headphonesChanged(state: SmartState, connected: List<Headphones>): Transition {
        val known = state.connected.map { it.key }.toSet()
        val added = connected.lastOrNull { it.key !in known }
        val next = state.copy(connected = connected)
        val current = state.device?.let { device -> connected.firstOrNull { it.key == device.key } }
        return when {
            state.inSession && current == null -> sessionDeviceLost(next)
            state.inSession -> sessionDeviceChanged(next, current!!, added)
            state.phase == Phase.DEVICE_DISCONNECTED && current != null -> detected(next, current)
            added != null -> detected(next, added)
            state.phase in DETECTED && current == null -> {
                val effects = listOf(Effect.CancelTimer(Timer.SETTLE), Effect.AnnounceDisconnected(state.device!!))
                Transition(idle(next), effects)
            }
            // More ports of the same device turned up, so wait again until the list is stable.
            state.phase in DETECTED && current != state.device ->
                Transition(next.copy(device = current), listOf(settleTimer(current!!)))
            state.phase in IDLE -> {
                val gone = state.connected.lastOrNull { old -> connected.none { it.key == old.key } }
                Transition(idle(next), listOfNotNull(gone?.let(Effect::AnnounceDisconnected)))
            }
            else -> Transition(next)
        }
    }

    private fun sessionDeviceLost(state: SmartState): Transition {
        val lost = state.device!!
        val leave = listOf(Effect.Close, Effect.AnnounceDisconnected(lost))
        val alternative = state.connected.lastOrNull { state.policy.startsAutomatically(it) }
        if (alternative != null && state.phase != Phase.PAUSED) {
            val start = begin(state.copy(attempts = 0), alternative)
            return start.copy(effects = leave + start.effects)
        }
        if (state.policy.onDisconnect == DisconnectAction.PAUSE && state.phase != Phase.PAUSED) {
            val waiting = state.copy(phase = Phase.DEVICE_DISCONNECTED, interruption = null)
            return Transition(waiting, leave + Effect.CancelTimer(Timer.RETRY) + Effect.StartTimer(Timer.HOLD, HOLD_MS))
        }
        return Transition(idle(state), leave + Effect.CancelTimer(Timer.RETRY))
    }

    private fun sessionDeviceChanged(state: SmartState, current: Headphones, added: Headphones?): Transition {
        val running = state.phase in RUNNING
        val target = if (added != null && running && state.policy.startsAutomatically(added)) added else current
        if (!running || target == state.device) return Transition(state.copy(device = target))
        val start = begin(state, target)
        val news = if (target === added) listOf(Effect.AnnounceConnected(target)) else emptyList()
        return start.copy(effects = listOf(Effect.Close) + news + start.effects)
    }

    private fun detected(
        state: SmartState,
        device: Headphones,
        resuming: Boolean = state.phase == Phase.DEVICE_DISCONNECTED && state.device?.key == device.key,
    ): Transition {
        val phase = if (device.kind == DeviceKind.BLUETOOTH) Phase.BLUETOOTH_DETECTED else Phase.HEADPHONE_DETECTED
        return Transition(
            state.copy(phase = phase, device = device, failure = null, interruption = null, attempts = 0, resumeKey = device.key.takeIf { resuming }),
            listOf(Effect.CancelTimer(Timer.HOLD), Effect.AnnounceConnected(device), settleTimer(device)),
        )
    }

    private fun settleTimer(device: Headphones) =
        Effect.StartTimer(Timer.SETTLE, if (device.kind == DeviceKind.BLUETOOTH) BLUETOOTH_SETTLE_MS else CABLE_SETTLE_MS)

    private fun timerFired(state: SmartState, timer: Timer): Transition = when (timer) {
        Timer.SETTLE -> if (state.phase in DETECTED) settled(state) else Transition(state)
        Timer.RETRY -> if (state.phase == Phase.RECOVERING) begin(state, state.device) else Transition(state)
        Timer.HOLD -> if (state.phase == Phase.DEVICE_DISCONNECTED) Transition(idle(state)) else Transition(state)
        Timer.STABLE -> Transition(if (state.phase == Phase.ACTIVE) state.copy(attempts = 0) else state)
    }

    private fun settled(state: SmartState): Transition {
        val device = state.device!!
        val wanted = state.policy.startsAutomatically(device) || state.resumeKey == device.key
        return when {
            !wanted -> Transition(idle(state))
            !state.permissionGranted -> Transition(state.copy(phase = Phase.PERMISSION_REQUIRED))
            !state.armed -> Transition(state.copy(phase = Phase.OS_RESTRICTED), listOf(Effect.PromptStart(device)))
            else -> begin(state, device)
        }
    }

    private fun begin(state: SmartState, device: Headphones?): Transition {
        if (device == null) return Transition(idle(state))
        val cleared = state.copy(phase = Phase.PREPARING, device = device, interruption = null, resumeKey = null)
        return Transition(cleared, listOf(Effect.CancelTimer(Timer.SETTLE), Effect.CancelTimer(Timer.HOLD), Effect.Open(device)))
    }

    private fun engineFailed(state: SmartState, failure: Failure): Transition {
        val failed = state.copy(failure = failure, interruption = null)
        return when {
            failure == Failure.PERMISSION_MISSING -> close(failed.copy(phase = Phase.PERMISSION_REQUIRED, permissionGranted = false))
            failure == Failure.BLOCKED_BY_ANDROID -> close(failed.copy(phase = Phase.OS_RESTRICTED)).let {
                it.copy(effects = it.effects + Effect.PromptStart(state.device!!))
            }
            failure.canRetry && state.attempts < MAX_ATTEMPTS -> close(failed.copy(phase = Phase.RECOVERING, attempts = state.attempts + 1)).let {
                it.copy(effects = it.effects + Effect.StartTimer(Timer.RETRY, FIRST_RETRY_MS shl state.attempts))
            }
            else -> close(failed.copy(phase = Phase.ERROR))
        }
    }

    private fun focusLost(state: SmartState, temporary: Boolean): Transition = when {
        !state.usesMicrophone && state.phase != Phase.INTERRUPTED -> Transition(state)
        // Another app took over for good, for example a music player. Taking the sound back without
        // being asked would be rude, so this waits for the user.
        !temporary -> close(state.copy(phase = Phase.PAUSED, interruption = Interruption.AUDIO_FOCUS))
        else -> close(state.copy(phase = Phase.INTERRUPTED, interruption = Interruption.AUDIO_FOCUS))
    }

    /** The streams stay open here: only a running recorder is told when it may hear again. */
    private fun microphoneSilenced(state: SmartState, silenced: Boolean): Transition = Transition(
        when {
            silenced && state.phase == Phase.ACTIVE ->
                state.copy(phase = Phase.INTERRUPTED, interruption = Interruption.MICROPHONE_IN_USE)
            !silenced && state.phase == Phase.INTERRUPTED && state.interruption == Interruption.MICROPHONE_IN_USE ->
                state.copy(phase = Phase.ACTIVE, interruption = null)
            else -> state
        },
    )

    private fun close(state: SmartState) = Transition(
        state,
        listOf(Effect.Close, Effect.CancelTimer(Timer.SETTLE), Effect.CancelTimer(Timer.RETRY), Effect.CancelTimer(Timer.HOLD), Effect.CancelTimer(Timer.STABLE)),
    )

    /** The resting phase that fits the settings and what is connected. */
    private fun idle(state: SmartState): SmartState = state.copy(
        phase = when {
            state.policy.mode == AutomationMode.OFF -> Phase.DISABLED
            !state.permissionGranted -> Phase.PERMISSION_REQUIRED
            state.connected.isEmpty() -> Phase.MONITORING
            else -> Phase.STANDBY
        },
        device = null, failure = null, interruption = null, attempts = 0, resumeKey = null,
    )

    private val RUNNING = setOf(Phase.PREPARING, Phase.STARTING, Phase.ACTIVE)
    private val DETECTED = setOf(Phase.HEADPHONE_DETECTED, Phase.BLUETOOTH_DETECTED)
    private val IDLE = setOf(Phase.DISABLED, Phase.PERMISSION_REQUIRED, Phase.STANDBY, Phase.MONITORING, Phase.ERROR, Phase.OS_RESTRICTED)
}
