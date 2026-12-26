package com.softwareanc.software_anc.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import com.softwareanc.audiocore.engine.Event

/** Keeps our claim on the phone's audio, including while a call interrupts us, to learn when it ends. */
class AudioFocus(context: Context, private val onEvent: (Event) -> Unit) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private var held: AudioFocusRequest? = null

    private val listener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_GAIN -> onEvent(Event.FocusRegained)
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> onEvent(Event.FocusLost(temporary = true))
            AudioManager.AUDIOFOCUS_LOSS -> {
                held = null
                onEvent(Event.FocusLost(temporary = false))
            }
            // A short notification sound may play on top.
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> Unit
        }
    }

    fun request(): Boolean {
        if (held != null) return true
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build(),
            )
            .setOnAudioFocusChangeListener(listener, Handler(Looper.getMainLooper()))
            .build()
        val granted = audio.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        if (granted) held = request
        return granted
    }

    fun release() {
        held?.let(audio::abandonAudioFocusRequest)
        held = null
    }
}
