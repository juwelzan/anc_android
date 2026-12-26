package com.softwareanc.audiocore.engine

/** How a sound device is attached. Mirrors the types Android reports, reduced to what matters here. */
public enum class Transport {
    WIRED_HEADSET, WIRED_HEADPHONES, USB_HEADSET, USB_DEVICE,
    BLUETOOTH_MEDIA, BLUETOOTH_CALL, BLE_HEADSET, HEARING_AID,
    PHONE_SPEAKER, PHONE_EARPIECE, PHONE_MICROPHONE, OTHER,
}

public enum class DeviceKind { WIRED, USB, BLUETOOTH }

/**
 * One input or output end point as Android lists it. A single headset usually has several.
 *
 * @property identity stable, anonymous identifier of the physical device, or empty if unknown.
 */
public data class AudioPort(
    val id: Int,
    val transport: Transport,
    val name: String,
    val identity: String,
    val isOutput: Boolean,
)

/** One physical headset or pair of headphones, assembled from its ports. */
public data class Headphones(
    val key: String,
    val kind: DeviceKind,
    val name: String,
    /** Plays media quality sound. Missing on call-only Bluetooth headsets. */
    val mediaOutput: AudioPort?,
    /** Plays through the two-way call link, the only way to use a Bluetooth microphone. */
    val callOutput: AudioPort?,
    val microphone: AudioPort?,
) {
    val hasMicrophone: Boolean get() = microphone != null || (kind == DeviceKind.BLUETOOTH && callOutput != null)

    public companion object {
        /** Groups [ports] into headphones, in the order in which their first port is listed. */
        public fun from(ports: List<AudioPort>): List<Headphones> = ports
            .mapNotNull { port -> kindOf(port.transport)?.let { it to port } }
            .groupBy { (kind, port) -> keyOf(kind, port) }
            .mapNotNull { (key, members) ->
                val kind = members.first().first
                val all = members.map { it.second }
                val outputs = all.filter { it.isOutput }
                if (outputs.isEmpty()) return@mapNotNull null
                val call = outputs.firstOrNull { it.transport == Transport.BLUETOOTH_CALL || it.transport == Transport.BLE_HEADSET }
                Headphones(
                    key = key,
                    kind = kind,
                    name = outputs.first().name.ifBlank { defaultName(kind) },
                    mediaOutput = outputs.firstOrNull { it.transport != Transport.BLUETOOTH_CALL },
                    callOutput = call,
                    microphone = all.firstOrNull { !it.isOutput },
                )
            }

        /** Null for the phone's own speaker and microphone, and for devices nobody wears. */
        private fun kindOf(transport: Transport): DeviceKind? = when (transport) {
            Transport.WIRED_HEADSET, Transport.WIRED_HEADPHONES -> DeviceKind.WIRED
            Transport.USB_HEADSET, Transport.USB_DEVICE -> DeviceKind.USB
            Transport.BLUETOOTH_MEDIA, Transport.BLUETOOTH_CALL, Transport.BLE_HEADSET, Transport.HEARING_AID -> DeviceKind.BLUETOOTH
            else -> null
        }

        /** The analog jack has no identity: whatever is plugged in is "the wired headphones". */
        private fun keyOf(kind: DeviceKind, port: AudioPort): String = when (kind) {
            DeviceKind.WIRED -> "wired"
            else -> "${kind.name.lowercase()}:${port.identity.ifBlank { port.name }}"
        }

        private fun defaultName(kind: DeviceKind) = when (kind) {
            DeviceKind.WIRED -> "Wired headphones"
            DeviceKind.USB -> "USB audio device"
            DeviceKind.BLUETOOTH -> "Bluetooth headphones"
        }
    }
}
