package com.softwareanc.software_anc.service

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.softwareanc.audiocore.engine.AutomationMode
import com.softwareanc.software_anc.MainActivity
import com.softwareanc.software_anc.R
import com.softwareanc.software_anc.controller

/**
 * Switches the background standby on and off and shows the current state.
 *
 * Switching on opens the app, because only a visible app may later use the microphone from the
 * background. A long press opens the app as well.
 */
class SmartTileService : TileService() {
    override fun onStartListening() {
        val tile = qsTile ?: return
        val controller = controller
        val on = controller.settings.mode != AutomationMode.OFF
        tile.state = if (on || controller.state.inSession) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.app_name)
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = StatusText.of(this, controller.state, controller.settings).title
        tile.updateTile()
    }

    override fun onClick() {
        val controller = controller
        if (controller.settings.mode != AutomationMode.OFF) {
            controller.updateSettings { it.copy(mode = AutomationMode.OFF) }
            onStartListening()
        } else {
            openApp()
        }
    }

    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).setAction(MainActivity.ACTION_TURN_ON).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 1, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
            startActivityAndCollapse(intent)
        }
    }

    companion object {
        /** Asks Android to refresh the tile. Without this it would show an old state. */
        fun refresh(context: Context) = requestListeningState(context, ComponentName(context, SmartTileService::class.java))
    }
}
