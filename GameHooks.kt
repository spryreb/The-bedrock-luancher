package com.example.bedrocklauncher

import android.util.Log

/**
 * Single place where every bubble toggle ends up.
 * The overlay UI works on its own, but changing what happens INSIDE Minecraft
 * (zoom, free look, name tag, item physics, resource packs, FPS) needs a
 * game-side module (native mod / patched game) that listens here.
 * Replace the Log call with your bridge (shared file, socket, JNI...).
 */
object GameHooks {
    private val state = mutableMapOf<String, Boolean>()

    fun get(key: String) = state[key] ?: false

    fun set(key: String, value: Boolean) {
        state[key] = value
        Log.d("GameHooks", "$key = $value")
    }

    fun fire(action: String) {
        Log.d("GameHooks", "action: $action")
    }
}
