package com.softwareanc.software_anc.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.softwareanc.software_anc.controller

/**
 * Returns to standby after a restart of the phone or an update, if the user had it switched on.
 *
 * The microphone stays closed: until the user opens the app or taps one of its controls, connecting
 * headphones only shows a notification.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            context.controller.ensureService()
        }
    }
}
