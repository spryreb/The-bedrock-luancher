package com.example.bedrocklauncher

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipFile

/**
 * The launcher's list of shader packs: one built-in default (Mirai, bundled in the app, can't be deleted)
 * and any packs the user imports. Only one pack is "on" at a time.
 *
 * Android does not let the launcher switch packs on inside Minecraft, so turning one on hands the file
 * to Minecraft to import. The player then activates it in Settings > Global Resources.
 */
object ShaderStore {
    const val BUILTIN_ID = "builtin-mirai"
    private const val BUILTIN_ASSET = "mirai.mcpack"
    private const val BUILTIN_ICON = "mirai_icon.png"
    private const val BUILTIN_SIZE = 46_684_298L
    private const val MAX_BYTES = 400L * 1024 * 1024

    class Pack(
        val id: String,
        val name: String,
        val description: String,
        val version: String,
        val builtIn: Boolean,
        val pbr: Boolean,
        val sizeBytes: Long,
        val icon: Bitmap?,
        val missing: Boolean
    )

    class Result(val pack: Pack?, val error: String?)

    fun dir(ctx: Context): File = File(ctx.filesDir, "shaders").apply { mkdirs() }
    private fun prefs(ctx: Context) = ctx.getSharedPreferences("shaders", Context.MODE_PRIVATE)

    fun enabledId(ctx: Context): String? = prefs(ctx).getString("enabled", null)
    /** Called whenever the list or the chosen pack changes, so an open menu can redraw. */
    @Volatile
    var onChanged: (() -> Unit)? = null

    fun setEnabled(ctx: Context, id: String?) {
        prefs(ctx).edit().putString("enabled", id).apply()
        onChanged?.invoke()
    }
    fun markInstalled(ctx: Context, id: String, value: Boolean) { prefs(ctx).edit().putBoolean("installed_$id", value).apply() }

    private fun builtinPresent(ctx: Context): Boolean {
        val listed = ctx.assets.list("")?.contains(BUILTIN_ASSET) == true
        if (!listed) return false
        return try {
            ctx.assets.openFd(BUILTIN_ASSET).use { it.length > 1_000_000L }
        } catch (_: Exception) {
            true // stored compressed: cannot ask for the length, but the file is there
        }
    }

    fun list(ctx: Context): List<Pack> {
        val packs = mutableListOf<Pack>()
        val icon = try { ctx.assets.open(BUILTIN_ICON).use { BitmapFactory.decodeStream(it) } } catch (_: Exception) { null }
        packs.add(
            Pack(
                BUILTIN_ID, "Mirai 5.0.0", "Realistic lighting by bambosan. The default shader.", "5.0.0",
                true, true, BUILTIN_SIZE, icon, !builtinPresent(ctx)
            )
        )
        val metas = dir(ctx).listFiles().orEmpty().filter { it.name.startsWith("user-") && it.extension == "json" }
        for (m in metas.sortedBy { it.name }) {
            try {
                val id = m.nameWithoutExtension
                val o = JSONObject(m.readText())
                val pack = File(dir(ctx), "$id.mcpack")
                if (!pack.exists()) continue
                val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
                val png = File(dir(ctx), "$id.png")
                val bmp = if (png.exists()) BitmapFactory.decodeFile(png.path, opts) else null
                packs.add(
                    Pack(
                        id, o.optString("name", id), o.optString("description", ""), o.optString("version", ""),
                        false, o.optBoolean("pbr", false), pack.length(), bmp, false
                    )
                )
            } catch (_: Exception) {
            }
        }
        return packs
    }

    private fun fail(file: File, msg: String): Result {
        file.delete()
        return Result(null, msg)
    }

    /** Copies a .mcpack/.zip, checks it is a real shader pack, and stores it. */
    fun importPack(ctx: Context, uri: Uri, displayName: String): Result {
        val id = "user-" + System.currentTimeMillis()
        val file = File(dir(ctx), "$id.mcpack")
        try {
            var total = 0L
            ctx.contentResolver.openInputStream(uri)!!.use { input ->
                file.outputStream().use { out ->
                    val buf = ByteArray(65536)
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > MAX_BYTES) throw Exception("The file is larger than 400 MB")
                        out.write(buf, 0, n)
                    }
                }
            }
            ZipFile(file).use { zip ->
                var prefix = ""
                var manifest = zip.getEntry("manifest.json")
                if (manifest == null) {
                    // Minecraft also accepts one top-level folder
                    val all = zip.entries()
                    while (all.hasMoreElements()) {
                        val e = all.nextElement()
                        val n = e.name
                        if (n.endsWith("/manifest.json") && n.count { it == '/' } == 1) {
                            manifest = e
                            prefix = n.removeSuffix("manifest.json")
                            break
                        }
                    }
                }
                if (manifest == null) return fail(file, "No manifest.json found, so this is not a Minecraft pack.")

                val m = JSONObject(zip.getInputStream(manifest).bufferedReader().use { it.readText() })
                val header = m.optJSONObject("header") ?: return fail(file, "The pack's manifest has no header.")

                var isResources = false
                val modules = m.optJSONArray("modules")
                if (modules != null) {
                    for (k in 0 until modules.length()) {
                        if (modules.getJSONObject(k).optString("type") == "resources") isResources = true
                    }
                }
                if (!isResources) return fail(file, "This is not a resource pack, so it can't be a shader.")

                var pbr = false
                val caps = m.optJSONArray("capabilities")
                if (caps != null) {
                    for (k in 0 until caps.length()) if (caps.getString(k) == "pbr") pbr = true
                }
                var hasMaterials = false
                val all = zip.entries()
                while (all.hasMoreElements()) {
                    val n = all.nextElement().name
                    if (n.contains("/materials/") && n.endsWith(".material.bin")) { hasMaterials = true; break }
                }
                if (!pbr && !hasMaterials) {
                    return fail(file, "This looks like a normal texture pack. A shader pack needs materials or the pbr capability.")
                }

                val verArr = header.optJSONArray("version")
                val version = if (verArr == null) "" else (0 until verArr.length()).joinToString(".") { verArr.get(it).toString() }
                val name = header.optString("name", displayName.substringBeforeLast('.')).replace(Regex("\u00A7."), "").trim()
                val desc = header.optString("description", "").replace(Regex("\u00A7."), "").trim()

                val meta = JSONObject()
                meta.put("name", name.ifEmpty { displayName })
                meta.put("description", desc)
                meta.put("version", version)
                meta.put("pbr", pbr)
                File(dir(ctx), "$id.json").writeText(meta.toString())

                val icon = zip.getEntry(prefix + "pack_icon.png")
                if (icon != null && icon.size in 1..4_000_000L) {
                    File(dir(ctx), "$id.png").outputStream().use { o -> zip.getInputStream(icon).copyTo(o) }
                }
            }
            val added = list(ctx).firstOrNull { it.id == id }
            onChanged?.invoke()
            return Result(added, if (added == null) "Could not read the imported pack" else null)
        } catch (e: Exception) {
            file.delete()
            File(dir(ctx), "$id.json").delete()
            File(dir(ctx), "$id.png").delete()
            return Result(null, "Could not import that file: " + (e.message ?: "unknown error"))
        }
    }

    /** Imported packs only. The default shader can't be deleted. */
    fun delete(ctx: Context, id: String): Boolean {
        if (id == BUILTIN_ID) return false
        File(dir(ctx), "$id.mcpack").delete()
        File(dir(ctx), "$id.json").delete()
        File(dir(ctx), "$id.png").delete()
        prefs(ctx).edit().remove("installed_$id").apply()
        if (enabledId(ctx) == id) setEnabled(ctx, null)
        onChanged?.invoke()
        return true
    }

    /** Makes sure the pack file exists on disk (the default one is unpacked from the app). Call on a background thread. */
    fun prepareFile(ctx: Context, id: String): File? {
        return try {
            if (id == BUILTIN_ID) {
                val f = File(dir(ctx), "$BUILTIN_ID.mcpack")
                if (!f.exists() || f.length() != BUILTIN_SIZE) {
                    val tmp = File(dir(ctx), "$BUILTIN_ID.tmp")
                    ctx.assets.open(BUILTIN_ASSET).use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                    f.delete()
                    tmp.renameTo(f)
                }
                if (f.exists()) f else null
            } else {
                File(dir(ctx), "$id.mcpack").takeIf { it.exists() }
            }
        } catch (_: Exception) {
            null
        }
    }

    /** The turned-on pack, if Minecraft has not been given it yet. Call on a background thread. */
    fun pendingFile(ctx: Context): File? {
        val id = enabledId(ctx) ?: return null
        if (prefs(ctx).getBoolean("installed_$id", false)) return null
        return prepareFile(ctx, id)
    }

    /** Prepares the pack file in the background, then opens Minecraft's import for it. Safe to call from a service. */
    fun handOver(ctx: Context, pkg: String, id: String, done: (String) -> Unit) {
        val app = ctx.applicationContext
        Thread {
            val file = prepareFile(app, id)
            Handler(Looper.getMainLooper()).post {
                if (file == null) {
                    done("Could not prepare the shader file")
                } else {
                    try {
                        app.startActivity(intentFor(pkg, file).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        markInstalled(app, id, true)
                        done("Now turn it on in Minecraft: Settings > Global Resources > Active")
                    } catch (e: Exception) {
                        done("Minecraft did not accept the pack")
                    }
                }
            }
        }.start()
    }

    fun intentFor(pkg: String, file: File): Intent {
        val uri = Uri.parse("content://com.example.bedrocklauncher.share/shaders/" + Uri.encode(file.name))
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "*/*")
            setPackage(pkg)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
}
