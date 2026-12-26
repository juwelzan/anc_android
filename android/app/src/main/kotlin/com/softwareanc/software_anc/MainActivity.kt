package com.softwareanc.software_anc

import android.content.Intent
import com.softwareanc.audiocore.engine.AutomationMode
import com.softwareanc.audiocore.engine.Event
import com.softwareanc.software_anc.bridge.FlutterBridge
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine

/** Shows the Flutter interface. Closing it changes nothing about a running session. */
class MainActivity : FlutterActivity() {
    private val bridge by lazy { FlutterBridge(this, controller) }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        bridge.attach(flutterEngine.dartExecutor.binaryMessenger)
    }

    override fun cleanUpFlutterEngine(flutterEngine: FlutterEngine) {
        bridge.detach(flutterEngine.dartExecutor.binaryMessenger)
        super.cleanUpFlutterEngine(flutterEngine)
    }

    override fun onStart() {
        super.onStart()
        controller.onPermissionsChanged()
        controller.send(Event.AppOpened)
        handle(intent)
        controller.ensureService()
        bridge.onVisible(true)
    }

    override fun onStop() {
        bridge.onVisible(false)
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        if (!bridge.onPermissionResult(requestCode, grantResults)) {
            super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        }
    }

    /** The Quick Settings tile was tapped to switch the app on. */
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
