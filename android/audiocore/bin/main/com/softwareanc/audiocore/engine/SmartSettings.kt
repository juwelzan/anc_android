package com.softwareanc.audiocore.engine

import com.softwareanc.audiocore.pipeline.ProcessingConfig
import com.softwareanc.audiocore.pipeline.ProcessingMode

/** What to do with one kind of headphones. */
public data class KindProfile(
    val autoStart: Boolean,
    val microphone: MicrophoneChoice = MicrophoneChoice.AUTOMATIC,
    /** Null uses the main sound settings. */
    val sound: ProcessingConfig? = null,
)

/** What the app remembers about one pair of headphones. Null means "as for its kind". */
public data class DeviceProfile(
    val key: String,
    val kind: DeviceKind,
    val name: String,
    val autoStart: Boolean? = null,
    val microphone: MicrophoneChoice? = null,
    val sound: ProcessingConfig? = null,
    /** When a session with it last ran, in ms since 1970. */
    val lastUsed: Long = 0,
)

public enum class CapsuleMotion { OFF, REDUCED, FULL }

/** The floating control. */
public data class CapsuleSettings(
    val enabled: Boolean = false,
    /** Shows it only for a while when headphones connect or a session starts. */
    val showOnConnect: Boolean = true,
    /** Seconds until it hides itself without a session. 0 keeps it. */
    val autoHideSeconds: Int = 8,
    val startExpanded: Boolean = false,
    val motion: CapsuleMotion = CapsuleMotion.FULL,
    val opacity: Float = 0.95f,
) {
    init {
        require(autoHideSeconds in 0..60) { "autoHideSeconds must be from 0 to 60, was $autoHideSeconds" }
        require(opacity in MIN_OPACITY..1f) { "opacity must be from $MIN_OPACITY to 1, was $opacity" }
    }

    public companion object {
        /** Below this it would be hard to find again. */
        public const val MIN_OPACITY: Float = 0.4f
    }
}

/** All settings of the app, with one owner on the Android side. */
public data class SmartSettings(
    val mode: AutomationMode = AutomationMode.OFF,
    val onDisconnect: DisconnectAction = DisconnectAction.STOP,
    val sound: ProcessingConfig = ProcessingConfig.preset(ProcessingMode.BALANCED),
    val kinds: Map<DeviceKind, KindProfile> = DEFAULT_KINDS,
    val devices: Map<String, DeviceProfile> = emptyMap(),
    val capsule: CapsuleSettings = CapsuleSettings(),
) {
    public val policy: AutomationPolicy
        get() = AutomationPolicy(
            mode,
            kinds.filterValues { it.autoStart }.keys,
            onDisconnect,
            devices.values.mapNotNull { device -> device.autoStart?.let { device.key to it } }.toMap(),
        )

    private fun kind(kind: DeviceKind) = kinds[kind] ?: DEFAULT_KINDS.getValue(kind)

    public fun soundFor(headphones: Headphones?): ProcessingConfig =
        headphones?.let { devices[it.key]?.sound ?: kind(it.kind).sound } ?: sound

    public fun microphoneFor(headphones: Headphones): MicrophoneChoice =
        devices[headphones.key]?.microphone ?: kind(headphones.kind).microphone

    /** Stores a changed sound where the current one came from: device, kind or main settings. */
    public fun withSound(headphones: Headphones?, sound: ProcessingConfig): SmartSettings {
        val device = headphones?.let { devices[it.key] }
        return when {
            device?.sound != null -> withDevice(device.copy(sound = sound))
            headphones != null && kind(headphones.kind).sound != null ->
                copy(kinds = kinds + (headphones.kind to kind(headphones.kind).copy(sound = sound)))
            else -> copy(sound = sound)
        }
    }

    public fun withDevice(device: DeviceProfile): SmartSettings = copy(devices = devices + (device.key to device))

    /** Notes that a session with [headphones] works. Drops the longest unused device above [MAX_DEVICES]. */
    public fun remembering(headphones: Headphones, now: Long): SmartSettings {
        val known = devices[headphones.key] ?: DeviceProfile(headphones.key, headphones.kind, headphones.name)
        val next = devices + (headphones.key to known.copy(name = headphones.name, lastUsed = now))
        return copy(devices = if (next.size <= MAX_DEVICES) next else next - next.values.minBy { it.lastUsed }.key)
    }

    public companion object {
        public const val MAX_DEVICES: Int = 20
        public val DEFAULT_KINDS: Map<DeviceKind, KindProfile> = mapOf(
            DeviceKind.WIRED to KindProfile(autoStart = true),
            DeviceKind.USB to KindProfile(autoStart = true),
            // The sound passes through a slow radio link, so the user should decide about it.
            DeviceKind.BLUETOOTH to KindProfile(autoStart = false),
        )
    }
}

/**
 * Turns settings into text pairs for storage and back.
 *
 * Reading never fails: a value that is missing, damaged or out of range is replaced by its default,
 * and everything else is kept.
 */
public object SettingsCodec {
    public fun encode(settings: SmartSettings): Map<String, String> = buildMap {
        put("mode", settings.mode.name)
        put("onDisconnect", settings.onDisconnect.name)
        putSound("sound", settings.sound)
        for ((kind, profile) in settings.kinds) {
            val path = "kind.${kind.name}"
            put("$path.autoStart", profile.autoStart.toString())
            put("$path.microphone", profile.microphone.name)
            profile.sound?.let { putSound("$path.sound", it) }
        }
        settings.devices.values.forEachIndexed { i, device ->
            val path = "device.$i"
            put("$path.key", device.key)
            put("$path.kind", device.kind.name)
            put("$path.name", device.name)
            put("$path.lastUsed", device.lastUsed.toString())
            device.autoStart?.let { put("$path.autoStart", it.toString()) }
            device.microphone?.let { put("$path.microphone", it.name) }
            device.sound?.let { putSound("$path.sound", it) }
        }
        val capsule = settings.capsule
        put("capsule.enabled", capsule.enabled.toString())
        put("capsule.showOnConnect", capsule.showOnConnect.toString())
        put("capsule.autoHideSeconds", capsule.autoHideSeconds.toString())
        put("capsule.startExpanded", capsule.startExpanded.toString())
        put("capsule.motion", capsule.motion.name)
        put("capsule.opacity", capsule.opacity.toString())
    }

    public fun decode(values: Map<String, String>): SmartSettings {
        val fallback = SmartSettings()
        val kinds = DeviceKind.entries.associateWith { kind ->
            val path = "kind.${kind.name}"
            val default = SmartSettings.DEFAULT_KINDS.getValue(kind)
            KindProfile(
                values.flag("$path.autoStart") ?: default.autoStart,
                values.choice<MicrophoneChoice>("$path.microphone") ?: default.microphone,
                values.sound("$path.sound"),
            )
        }
        val devices = (0 until SmartSettings.MAX_DEVICES).mapNotNull { values.device("device.$it") }
        return SmartSettings(
            values.choice<AutomationMode>("mode") ?: fallback.mode,
            values.choice<DisconnectAction>("onDisconnect") ?: fallback.onDisconnect,
            values.sound("sound") ?: fallback.sound,
            kinds,
            devices.associateBy { it.key },
            values.capsule(fallback.capsule),
        )
    }

    private fun MutableMap<String, String>.putSound(path: String, sound: ProcessingConfig) {
        put("$path.mode", sound.mode.name)
        put("$path.strength", sound.strength.toString())
        put("$path.voiceEnhancement", sound.voiceEnhancement.toString())
        put("$path.highPassHz", sound.highPassHz.toString())
        put("$path.gateEnabled", sound.gateEnabled.toString())
        put("$path.gateThresholdDb", sound.gateThresholdDb.toString())
        put("$path.autoLevel", sound.autoLevel.toString())
        put("$path.outputGainDb", sound.outputGainDb.toString())
        put("$path.adaptive", sound.adaptive.toString())
    }

    private fun Map<String, String>.sound(path: String): ProcessingConfig? {
        val mode = choice<ProcessingMode>("$path.mode") ?: return null
        val preset = ProcessingConfig.preset(mode)
        return ProcessingConfig(
            mode,
            number("$path.strength", ProcessingConfig.STRENGTH) ?: preset.strength,
            number("$path.voiceEnhancement", ProcessingConfig.VOICE_ENHANCEMENT) ?: preset.voiceEnhancement,
            number("$path.highPassHz", ProcessingConfig.HIGH_PASS_HZ) ?: preset.highPassHz,
            flag("$path.gateEnabled") ?: preset.gateEnabled,
            number("$path.gateThresholdDb", ProcessingConfig.GATE_THRESHOLD_DB) ?: preset.gateThresholdDb,
            flag("$path.autoLevel") ?: preset.autoLevel,
            number("$path.outputGainDb", ProcessingConfig.OUTPUT_GAIN_DB) ?: preset.outputGainDb,
            flag("$path.adaptive") ?: preset.adaptive,
        )
    }

    private fun Map<String, String>.device(path: String): DeviceProfile? {
        val key = this["$path.key"]?.takeIf { it.isNotBlank() } ?: return null
        val kind = choice<DeviceKind>("$path.kind") ?: return null
        return DeviceProfile(
            key, kind, this["$path.name"].orEmpty(), flag("$path.autoStart"), choice<MicrophoneChoice>("$path.microphone"),
            sound("$path.sound"), this["$path.lastUsed"]?.toLongOrNull() ?: 0,
        )
    }

    private fun Map<String, String>.capsule(fallback: CapsuleSettings) = CapsuleSettings(
        flag("capsule.enabled") ?: fallback.enabled,
        flag("capsule.showOnConnect") ?: fallback.showOnConnect,
        this["capsule.autoHideSeconds"]?.toIntOrNull()?.takeIf { it in 0..60 } ?: fallback.autoHideSeconds,
        flag("capsule.startExpanded") ?: fallback.startExpanded,
        choice<CapsuleMotion>("capsule.motion") ?: fallback.motion,
        number("capsule.opacity", CapsuleSettings.MIN_OPACITY..1f) ?: fallback.opacity,
    )

    private fun Map<String, String>.flag(key: String) = this[key]?.toBooleanStrictOrNull()
    private fun Map<String, String>.number(key: String, range: ClosedFloatingPointRange<Float>) =
        this[key]?.toFloatOrNull()?.takeIf { it.isFinite() && it in range }

    private inline fun <reified T : Enum<T>> Map<String, String>.choice(key: String): T? =
        this[key]?.let { name -> enumValues<T>().firstOrNull { it.name == name } }
}
