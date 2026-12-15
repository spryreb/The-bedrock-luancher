package com.example.bedrocklauncher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Launch-time hand-off for the client features.
 *
 * What it really does: keeps a live feature config (filesDir/client/config.json) that is
 * rewritten whenever a switch changes, and looks for native client libraries (.so files in
 * filesDir/mods).
 *
 * What it does NOT do: put code into the Minecraft process. Android does not let one app load
 * code into another app, so loading a client library has to be done by a native loader that
 * lives inside the game. Until such a library exists, features only run as launcher overlays.
 */
object Injector {
    class Report(val libraries: List<String>, val loaded: Boolean, val message: String)

    private val FEATURES = listOf(
        "zoom", "free_look", "own_name_tag", "item_physics", "replay_mod", "proximity_voice", "voice_chat"
    )

    fun modsDir(ctx: Context): File = File(ctx.filesDir, "mods").apply { mkdirs() }

    fun writeConfig(ctx: Context) {
        val libs = modsDir(ctx).listFiles().orEmpty().filter { it.extension == "so" }.map { it.name }
        val features = JSONObject()
        FEATURES.forEach { features.put(it, GameHooks.get(it)) }
        val cfg = JSONObject()
        cfg.put("client", "Spry CLIENT BE")
        cfg.put("features", features)
        cfg.put("libraries", JSONArray(libs))
        val dir = File(ctx.filesDir, "client").apply { mkdirs() }
        File(dir, "config.json").writeText(cfg.toString(2))
    }

    fun prepare(ctx: Context): Report {
        val app = ctx.applicationContext
        GameHooks.onChange = { _, _ -> try { writeConfig(app) } catch (_: Exception) {} }
        writeConfig(app)
        val libs = modsDir(app).listFiles().orEmpty().filter { it.extension == "so" }.map { it.name }
        val msg = if (libs.isEmpty())
            "No client library found. Features run as launcher overlays only."
        else
            "Found ${libs.size} client library file(s), but nothing inside the game loads them yet."
        return Report(libs, false, msg)
    }
}
