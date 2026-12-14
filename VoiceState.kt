package com.example.bedrocklauncher

import android.os.Handler
import android.os.Looper

/**
 * Who is talking in proximity voice chat right now.
 * The voice module (or any code that hears players) calls setSpeaking(name, true/false).
 * The name-tag HUD and the replay recorder both listen to this.
 */
object VoiceState {
    private val speaking = mutableSetOf<String>()
    private val known = linkedSetOf<String>()
    private val main = Handler(Looper.getMainLooper())

    @Volatile
    var listener: (() -> Unit)? = null

    fun setSpeaking(name: String, on: Boolean) {
        synchronized(this) {
            known.add(name)
            if (on) speaking.add(name) else speaking.remove(name)
        }
        Recorder.voice(name, on)
        main.post { listener?.invoke() }
    }

    fun isSpeaking(name: String): Boolean = synchronized(this) { name in speaking }

    fun knownPlayers(): List<String> = synchronized(this) { known.toList() }
}
