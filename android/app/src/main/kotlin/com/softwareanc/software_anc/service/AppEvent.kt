package com.softwareanc.software_anc.service

/** Things that happened, for the interface and the event list in the diagnostics. */
enum class AppEventType {
    DEVICE_CONNECTED, DEVICE_DISCONNECTED, BLUETOOTH_CONNECTED, WIRED_CONNECTED,
    ENGINE_STARTING, ENGINE_STARTED, ENGINE_PAUSED, ENGINE_STOPPED, ENGINE_ERROR,
    ROUTE_CHANGED, PERMISSION_REQUIRED, OVERLAY_CHANGED, NOTIFICATION_ACTION, SERVICE_RECOVERED, AUDIO_FOCUS_CHANGED,
}

class AppEvent(val type: AppEventType, val detail: String, val timeMillis: Long)
