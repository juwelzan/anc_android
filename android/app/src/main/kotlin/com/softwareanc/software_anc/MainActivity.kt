package com.softwareanc.software_anc

import android.content.Intent
import com.softwareanc.audiocore.engine.AutomationMode
import com.softwareanc.audiocore.engine.Event
import io.flutter.embedding.android.FlutterActivity

/** Shows the Flutter interface. Closing it changes nothing about a running session. */
class MainActivity : FlutterActivity() {
    override fun onStart() {
        super.onStart()
        controller.onPermissionsChanged()
        controller.send(Event.AppOpened)
        handle(intent)
        controller.ensureService()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    private fun handle(intent: Intent?) {
        if (intent?.action != ACTION_TURN_ON) return
        intent.action = Intent.ACTION_MAIN
        if (!controller.store.onboardingDone) return
        controller.updateSettings { if (it.mode == AutomationMode.OFF) it.copy(mode = AutomationMode.SMART) else it }
    }

    companion object {
        const val ACTION_TURN_ON = "com.softwareanc.action.TURN_ON"
    }
}
