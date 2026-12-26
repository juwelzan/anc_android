package com.softwareanc.software_anc.service

import android.content.Context
import com.softwareanc.audiocore.engine.Failure
import com.softwareanc.audiocore.engine.Interruption
import com.softwareanc.audiocore.engine.Phase
import com.softwareanc.audiocore.engine.SmartSettings
import com.softwareanc.audiocore.engine.SmartState
import com.softwareanc.audiocore.pipeline.ProcessingMode
import com.softwareanc.software_anc.R

/** The current state in words, shared by notification, floating control and tile. */
class StatusText(val title: String, val detail: String) {
    companion object {
        fun of(context: Context, state: SmartState, settings: SmartSettings): StatusText {
            fun text(id: Int, vararg args: Any) = context.getString(id, *args)
            val device = (state.device ?: state.connected.lastOrNull())?.name ?: text(R.string.headphones)
            val mode = text(modeName(settings.soundFor(state.device).mode))
            return when (state.phase) {
                Phase.DISABLED -> StatusText(text(R.string.status_off), text(R.string.status_off_detail))
                Phase.PERMISSION_REQUIRED -> StatusText(text(R.string.status_permission), text(R.string.status_permission_detail))
                Phase.STANDBY -> StatusText(text(R.string.status_connected, device), text(R.string.status_standby_detail))
                Phase.MONITORING -> StatusText(text(R.string.status_waiting), text(R.string.status_microphone_off))
                Phase.HEADPHONE_DETECTED, Phase.BLUETOOTH_DETECTED ->
                    StatusText(text(R.string.status_connected, device), text(R.string.status_checking))
                Phase.PREPARING, Phase.STARTING -> StatusText(text(R.string.status_starting), device)
                Phase.ACTIVE -> StatusText(text(R.string.status_active), "$device · $mode")
                Phase.PAUSED -> StatusText(text(R.string.status_paused), text(R.string.status_microphone_off))
                Phase.DEVICE_DISCONNECTED -> StatusText(text(R.string.status_disconnected, device), text(R.string.status_disconnected_detail))
                Phase.INTERRUPTED -> StatusText(
                    text(R.string.status_interrupted),
                    text(if (state.interruption == Interruption.MICROPHONE_IN_USE) R.string.status_microphone_busy else R.string.status_audio_busy),
                )
                Phase.RECOVERING -> StatusText(text(R.string.status_recovering), text(failure(state.failure)))
                Phase.ERROR -> StatusText(text(R.string.status_error), text(failure(state.failure)))
                Phase.OS_RESTRICTED -> StatusText(text(R.string.status_restricted, device), text(R.string.status_restricted_detail))
            }
        }

        fun modeName(mode: ProcessingMode): Int = when (mode) {
            ProcessingMode.NATURAL -> R.string.mode_natural
            ProcessingMode.BALANCED -> R.string.mode_balanced
            ProcessingMode.STRONG -> R.string.mode_strong
            ProcessingMode.STUDIO -> R.string.mode_studio
            ProcessingMode.CUSTOM -> R.string.mode_custom
        }

        private fun failure(failure: Failure?): Int = when (failure) {
            Failure.NO_HEADPHONES -> R.string.failure_no_headphones
            Failure.UNSUPPORTED_DEVICE -> R.string.failure_unsupported
            Failure.MICROPHONE_UNAVAILABLE -> R.string.failure_microphone
            Failure.OUTPUT_UNAVAILABLE -> R.string.failure_output
            Failure.CALL_LINK_FAILED -> R.string.failure_call_link
            Failure.STREAM_LOST -> R.string.failure_stream
            Failure.AUDIO_FOCUS_DENIED -> R.string.failure_focus
            Failure.BLOCKED_BY_ANDROID -> R.string.failure_blocked
            Failure.PERMISSION_MISSING -> R.string.status_permission_detail
            Failure.INTERNAL, null -> R.string.failure_internal
        }
    }
}
