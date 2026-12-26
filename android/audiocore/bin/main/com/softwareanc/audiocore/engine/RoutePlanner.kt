package com.softwareanc.audiocore.engine

public enum class MicrophoneChoice { AUTOMATIC, PHONE, HEADSET }

/** Android offers two very different paths; which one is used decides quality and latency. */
public enum class RouteType {
    /** Media quality output. The microphone is the phone's or, on a cable, the headset's. */
    MEDIA,

    /** Two-way call link. Needed for a Bluetooth microphone; speech quality only. */
    CALL,
}

public enum class RouteNote { NONE, HEADSET_HAS_NO_MICROPHONE, CALL_QUALITY_ONLY }

public data class RoutePlan(
    val type: RouteType,
    val output: AudioPort,
    /** Null lets Android pick the phone's microphone, or the headset's on a call link. */
    val input: AudioPort?,
    val usesHeadsetMicrophone: Boolean,
    val sampleRate: Int,
    val note: RouteNote = RouteNote.NONE,
)

/** Decides how to reach a pair of headphones. Pure logic, so every combination can be tested. */
public object RoutePlanner {
    private const val MEDIA_RATE = 48_000

    /** Rate of wide-band Bluetooth call audio. */
    private const val CALL_RATE = 16_000

    /** Returns null when the device offers no usable output. */
    public fun plan(headphones: Headphones, choice: MicrophoneChoice): RoutePlan? = when (headphones.kind) {
        DeviceKind.WIRED, DeviceKind.USB -> planCable(headphones, choice)
        DeviceKind.BLUETOOTH -> planBluetooth(headphones, choice)
    }

    private fun planCable(headphones: Headphones, choice: MicrophoneChoice): RoutePlan? {
        val output = headphones.mediaOutput ?: return null
        // A headset microphone hangs close to the mouth, so it wins unless the user objects.
        val microphone = headphones.microphone.takeIf { choice != MicrophoneChoice.PHONE }
        val missing = choice == MicrophoneChoice.HEADSET && microphone == null
        return RoutePlan(
            RouteType.MEDIA, output, microphone, microphone != null, MEDIA_RATE,
            if (missing) RouteNote.HEADSET_HAS_NO_MICROPHONE else RouteNote.NONE,
        )
    }

    private fun planBluetooth(headphones: Headphones, choice: MicrophoneChoice): RoutePlan? {
        val media = headphones.mediaOutput
        val call = headphones.callOutput
        // Media quality with the phone's microphone sounds far better than a call link, so the call
        // link is used only on request or when there is nothing else.
        if (call != null && (choice == MicrophoneChoice.HEADSET || media == null)) {
            val useHeadset = choice != MicrophoneChoice.PHONE
            return RoutePlan(
                RouteType.CALL, call, headphones.microphone.takeIf { useHeadset }, useHeadset, CALL_RATE,
                RouteNote.CALL_QUALITY_ONLY,
            )
        }
        if (media == null) return null
        val missing = choice == MicrophoneChoice.HEADSET
        return RoutePlan(
            RouteType.MEDIA, media, null, false, MEDIA_RATE,
            if (missing) RouteNote.HEADSET_HAS_NO_MICROPHONE else RouteNote.NONE,
        )
    }
}
