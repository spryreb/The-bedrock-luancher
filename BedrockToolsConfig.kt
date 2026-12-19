package com.example.bedrocklauncher

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import org.json.JSONObject

/**
 * Edits the settings file of the BedrockTools mod (games/BedrockTools/config.json) so Motion Blur can be
 * turned on or off from the launcher. BedrockTools reads the file when the game starts, so a change shows up
 * the next time Minecraft opens. The user picks the BedrockTools folder once; Android needs that permission.
 */
object BedrockToolsConfig {
    private const val FILE = "config.json"
    private const val MODULE = "Motion Blur"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("shaders", Context.MODE_PRIVATE)

    fun folder(ctx: Context): Uri? = prefs(ctx).getString("bt_folder", null)?.let { Uri.parse(it) }

    fun setFolder(ctx: Context, uri: Uri) {
        prefs(ctx).edit().putString("bt_folder", uri.toString()).apply()
    }

    private fun findConfig(ctx: Context, tree: Uri): Child? =
        Files.children(ctx, tree, DocumentsContract.getTreeDocumentId(tree)).firstOrNull { it.name == FILE }

    private fun load(ctx: Context, tree: Uri): JSONObject {
        val file = findConfig(ctx, tree) ?: return JSONObject()
        val uri = DocumentsContract.buildDocumentUriUsingTree(tree, file.id)
        val text = ctx.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
        return if (text.isBlank()) JSONObject() else JSONObject(text)
    }

    /** True/false as saved in the file, or null when the folder has not been picked or can't be read. */
    fun readMotionBlur(ctx: Context): Boolean? {
        val tree = folder(ctx) ?: return null
        return try {
            val module = load(ctx, tree).optJSONObject("Modules")?.optJSONObject(MODULE)
            module?.optBoolean("masterEnabled", false) ?: false
        } catch (_: Exception) {
            null
        }
    }

    /** Sets Motion Blur on/off and/or its strength. Returns an error message, or null when it worked. */
    fun setMotionBlur(ctx: Context, on: Boolean?, intensity: Double?): String? {
        val tree = folder(ctx) ?: return "Pick the BedrockTools folder first"
        return try {
            val root = load(ctx, tree)
            val modules = root.optJSONObject("Modules") ?: JSONObject().also { root.put("Modules", it) }
            val module = modules.optJSONObject(MODULE) ?: JSONObject().also { modules.put(MODULE, it) }
            if (on != null) module.put("masterEnabled", on)
            if (intensity != null) module.put("intensity", intensity)

            val existing = findConfig(ctx, tree)
            val target = if (existing != null) {
                DocumentsContract.buildDocumentUriUsingTree(tree, existing.id)
            } else {
                val parent = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
                DocumentsContract.createDocument(ctx.contentResolver, parent, "application/json", FILE)
                    ?: return "Could not create config.json in that folder"
            }
            ctx.contentResolver.openOutputStream(target, "wt")!!.use { it.write(root.toString().toByteArray(Charsets.UTF_8)) }
            null
        } catch (e: Exception) {
            "Could not update the BedrockTools settings: " + (e.message ?: "unknown error")
        }
    }
}
