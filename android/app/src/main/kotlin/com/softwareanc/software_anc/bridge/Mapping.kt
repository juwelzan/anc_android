package com.softwareanc.software_anc.bridge

import com.softwareanc.audiocore.engine.AutomationMode
import com.softwareanc.audiocore.engine.CapsuleMotion
import com.softwareanc.audiocore.engine.CapsuleSettings
import com.softwareanc.audiocore.engine.DeviceKind
import com.softwareanc.audiocore.engine.DeviceProfile
import com.softwareanc.audiocore.engine.Headphones
import com.softwareanc.audiocore.engine.KindProfile
import com.softwareanc.audiocore.engine.MicrophoneChoice
import com.softwareanc.audiocore.engine.RouteNote
import com.softwareanc.audiocore.engine.RoutePlan
import com.softwareanc.audiocore.engine.RouteType
import com.softwareanc.audiocore.engine.SmartSettings
import com.softwareanc.audiocore.engine.SmartState
import com.softwareanc.audiocore.pipeline.ProcessingConfig
import com.softwareanc.software_anc.audio.LiveStatus
import com.softwareanc.software_anc.service.AppEvent

// Translation between the engine's own types and the generated ones the interface sees. Enums on
// both sides use the same names; MappingTest checks that for every value.

inline fun <reified T : Enum<T>> Enum<*>.mapped(): T = enumValueOf(name)

fun ProcessingConfig.toApi() = SoundSettings(
    mode.mapped(), strength.toDouble(), voiceEnhancement.toDouble(), highPassHz.toDouble(), gateEnabled,
    gateThresholdDb.toDouble(), autoLevel, outputGainDb.toDouble(), adaptive,
)

/** Fails with a clear message if a value is out of range. */
fun SoundSettings.toCore() = ProcessingConfig(
    mode.mapped(), strength.toFloat(), voiceEnhancement.toFloat(), highPassHz.toFloat(), gateEnabled,
    gateThresholdDb.toFloat(), autoLevel, outputGainDb.toFloat(), adaptive,
)

fun Headphones.toApi() = HeadphonesInfo(key, kind.mapped(), name, hasMicrophone, mediaOutput != null)

fun DeviceProfile.toApi() = DeviceSettings(key, kind.mapped(), name, lastUsed, autoStart, microphone?.mapped(), sound?.toApi())

fun DeviceSettings.toCore() = DeviceProfile(key, kind.mapped(), name, autoStart, microphone?.mapped(), sound?.toCore(), lastUsed)

fun KindSettings.toCore() = KindProfile(autoStart, microphone.mapped<MicrophoneChoice>(), sound?.toCore())

fun CapsuleSettings.toApi() =
    CapsuleOptions(enabled, showOnConnect, autoHideSeconds.toLong(), startExpanded, motion.mapped(), opacity.toDouble())

fun CapsuleOptions.toCore() =
    CapsuleSettings(enabled, showOnConnect, autoHideSeconds.toInt(), startExpanded, motion.mapped<CapsuleMotion>(), opacity.toFloat())

fun RoutePlan.toApi() = RouteInfo(type == RouteType.CALL, usesHeadsetMicrophone, note == RouteNote.HEADSET_HAS_NO_MICROPHONE, sampleRate.toLong())

fun AppEvent.toApi() = NativeEvent(type.mapped(), detail, timeMillis)

fun statusOf(
    state: SmartState,
    settings: SmartSettings,
    plan: RoutePlan?,
    permissions: PermissionStatus,
    overlayVisible: Boolean,
    bypass: Boolean,
    onboardingDone: Boolean,
) = AppStatus(
    phase = state.phase.mapped(),
    failure = state.failure?.mapped(),
    interruption = state.interruption?.mapped(),
    device = state.device?.toApi(),
    connected = state.connected.map { it.toApi() },
    route = plan?.takeIf { state.usesMicrophone }?.toApi(),
    automation = settings.mode.mapped(),
    onDisconnect = settings.onDisconnect.mapped(),
    sound = settings.soundFor(state.device).toApi(),
    kinds = DeviceKind.entries.map { kind ->
        val profile = settings.kinds[kind] ?: SmartSettings.DEFAULT_KINDS.getValue(kind)
        KindSettings(kind.mapped(), profile.autoStart, profile.microphone.mapped(), profile.sound?.toApi())
    },
    devices = settings.devices.values.sortedByDescending { it.lastUsed }.map { it.toApi() },
    capsule = settings.capsule.toApi(),
    permissions = permissions,
    armed = state.armed,
    overlayVisible = overlayVisible,
    bypass = bypass,
    onboardingDone = onboardingDone,
)

fun LiveStatus.toApi() = LiveData(
    sequence = sequence,
    inputDb = inputDb.toDouble(),
    inputPeakDb = inputPeakDb.toDouble(),
    outputDb = outputDb.toDouble(),
    noiseDb = noiseDb.toDouble(),
    reductionDb = reductionDb.toDouble(),
    voiceProbability = voiceProbability.toDouble(),
    voiceActive = voiceActive,
    environment = environment.mapped(),
    environmentConfidence = environmentConfidence.toDouble(),
    mainsHz = mainsHz.toDouble(),
    howlMuting = howlMuting,
    howlDetections = howlDetections.toLong(),
    clippedSamples = clippedSamples,
    inputBands = inputBands.toDoubles(),
    noiseBands = noiseBands.toDoubles(),
    outputBands = outputBands.toDoubles(),
    inputWave = inputWave.toDoubles(),
    outputWave = outputWave.toDoubles(),
    processingMeanMicros = processingMeanMicros.toDouble(),
    processingP99Micros = processingP99Micros.toDouble(),
    processingMaxMicros = processingMaxMicros.toDouble(),
    blockMicros = blockMicros.toDouble(),
    sampleRate = sampleRate.toLong(),
    lowLatencyOutput = lowLatencyOutput,
    bufferMs = bufferMs.toDouble(),
    underruns = underruns.toLong(),
    droppedBlocks = droppedBlocks.toLong(),
    muted = muted,
    inputName = inputName,
    outputName = outputName,
    latencyMs = latencyMs?.toDouble(),
)

private fun FloatArray.toDoubles() = DoubleArray(size) { this[it].toDouble() }
