package com.softwareanc.software_anc

import android.app.Application
import android.content.Context
import com.softwareanc.software_anc.service.SmartAudioController

/** Holds the one controller of this process. The interface and the service come and go around it. */
class App : Application() {
    lateinit var controller: SmartAudioController
        private set

    override fun onCreate() {
        super.onCreate()
        controller = SmartAudioController(this)
        controller.start()
    }
}

val Context.controller: SmartAudioController get() = (applicationContext as App).controller
