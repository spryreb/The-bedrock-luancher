package com.example.bedrocklauncher

import android.content.Context
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.GLES20
import android.provider.DocumentsContract
import android.util.Base64
import org.json.JSONObject

/**
 * tiers.bin is a base64-encoded JSON list that maps a GPU name to a tier number ({"gpu": {"Adreno (TM) 740": 5, ...}}).
 * The bundled file marks 385 GPUs as the top tier (5). This class reads it, lets the user add their own GPU
 * if it is missing, and writes the file into a folder the user picked.
 */
object TiersFile {
    private const val ASSET = "tiers.bin"
    private const val TIER = 5

    private fun prefs(ctx: Context) = ctx.getSharedPreferences("shaders", Context.MODE_PRIVATE)

    /** GPU name -> tier: the bundled list plus any GPUs the user added. */
    fun entries(ctx: Context): LinkedHashMap<String, Int> {
        val out = LinkedHashMap<String, Int>()
        try {
            val raw = ctx.assets.open(ASSET).use { it.readBytes() }
            val json = JSONObject(String(Base64.decode(raw, Base64.DEFAULT), Charsets.UTF_8))
            val gpu = json.getJSONObject("gpu")
            val keys = gpu.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                out[k] = gpu.getInt(k)
            }
        } catch (_: Exception) {
        }
        prefs(ctx).getStringSet("extra_gpus", emptySet())?.forEach { out[it] = TIER }
        return out
    }

    fun contains(ctx: Context, gpu: String): Boolean = entries(ctx).containsKey(gpu.trim())

    fun addExtra(ctx: Context, gpu: String) {
        val set = (prefs(ctx).getStringSet("extra_gpus", emptySet()) ?: emptySet()).toMutableSet()
        set.add(gpu.trim())
        prefs(ctx).edit().putStringSet("extra_gpus", set).apply()
    }

    /** The file contents exactly as Minecraft expects: base64 of compact JSON. */
    fun encode(ctx: Context): ByteArray {
        val gpu = JSONObject()
        for ((name, tier) in entries(ctx)) gpu.put(name, tier)
        val root = JSONObject()
        root.put("gpu", gpu)
        return Base64.encode(root.toString().toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
    }

    /** Writes tiers.bin into the chosen folder (replacing an old one). Returns an error message or null. */
    fun installTo(ctx: Context, tree: Uri): String? {
        return try {
            val resolver = ctx.contentResolver
            val rootId = DocumentsContract.getTreeDocumentId(tree)
            val existing = Files.children(ctx, tree, rootId).firstOrNull { it.name == "tiers.bin" }
            if (existing != null) {
                DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, existing.id))
            }
            val parent = DocumentsContract.buildDocumentUriUsingTree(tree, rootId)
            val doc = DocumentsContract.createDocument(resolver, parent, "application/octet-stream", "tiers.bin")
                ?: return "Android would not let the launcher create a file in that folder"
            resolver.openOutputStream(doc, "wt")!!.use { it.write(encode(ctx)) }
            null
        } catch (e: Exception) {
            "Could not write tiers.bin: " + (e.message ?: "unknown error")
        }
    }

    /** Called on every launch: refreshes tiers.bin in the folder chosen earlier, if there is one. */
    fun installSaved(ctx: Context) {
        val saved = prefs(ctx).getString("tiers_folder", null) ?: return
        installTo(ctx, Uri.parse(saved))
    }

    /** Reads this phone's GPU name (the same text Minecraft matches against). Call on a background thread. */
    fun detectGpu(): String? {
        try {
            val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val version = IntArray(2)
            if (!EGL14.eglInitialize(display, version, 0, version, 1)) return null
            val attribs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val count = IntArray(1)
            EGL14.eglChooseConfig(display, attribs, 0, configs, 0, 1, count, 0)
            if (count[0] == 0) return null
            val context = EGL14.eglCreateContext(
                display, configs[0], EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0
            )
            val surface = EGL14.eglCreatePbufferSurface(
                display, configs[0], intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0
            )
            EGL14.eglMakeCurrent(display, surface, surface, context)
            val name = GLES20.glGetString(GLES20.GL_RENDERER)
            EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            EGL14.eglDestroySurface(display, surface)
            EGL14.eglDestroyContext(display, context)
            EGL14.eglTerminate(display)
            return name?.trim()
        } catch (e: Exception) {
            return null
        }
    }
}
