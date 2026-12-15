package com.example.bedrocklauncher

import android.os.Handler
import android.os.Looper

/**
 * Who is talking in proximity voice chat right now.
 * VoiceNet (and anything else that hears players) calls setSpeaking(name, true/false).
 * The name-tag HUD and the replay recorder both listen to this.
 */
object VoiceState {
    private val speaking = mutableSetOf<String>()
    private val known = linkedSetOf<String>()
    private val main = Handler(Looper.getMainLooper())

    @Volatile
    var listener: (() -> Unit)? = null

    fun setSpeaking(name: String, on: Boolean) {
        var changed = false
        var flipped = false
        synchronized(this) {
            if (known.add(name)) changed = true
            val was = name in speaking
            if (on) speaking.add(name) else speaking.remove(name)
            if (was != on) { changed = true; flipped = true }
        }
        if (flipped) Recorder.voice(name, on) // only real start/stop moments go into replays
        if (changed) main.post { listener?.invoke() }
    }

    fun seen(name: String) {
        val added = synchronized(this) { known.add(name) }
        if (added) main.post { listener?.invoke() }
    }

    fun isSpeaking(name: String): Boolean = synchronized(this) { name in speaking }

    fun knownPlayers(): List<String> = synchronized(this) { known.toList() }
}
