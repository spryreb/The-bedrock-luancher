package com.example.bedrocklauncher

import android.content.Context
import android.net.Uri
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipFile

/**
 * Reads replays made by the "Playback" mod (a Windows/LeviLamina client mod).
 *
 * A .playback file is a ZIP holding metadata.json, icon.png, resource_packs/, sounds/ and the recorded
 * data chunks (a binary packet stream only the mod itself can replay). This class imports everything the
 * launcher can honestly use: the details, the thumbnail, the pack list and the editor's camera path.
 * It does NOT decode the recorded world, so nothing can be played back on the phone.
 */
object PlaybackImport {
    class Result(val replay: Replay?, val error: String?)

    private const val MAX_META = 1_048_576L
    private const val MAX_ICON = 16_000_000L

    fun importArchive(ctx: Context, uri: Uri, displayName: String): Result {
        val id = System.currentTimeMillis().toString()
        val archive = ReplayStore.archiveFile(ctx, id)
        try {
            ctx.contentResolver.openInputStream(uri)!!.use { i ->
                archive.outputStream().use { o -> i.copyTo(o) }
            }
            ZipFile(archive).use { zip ->
                val metaEntry = zip.getEntry("metadata.json")
                    ?: return fail(archive, "That file has no metadata.json, so it is not a Playback replay.")
                if (metaEntry.size > MAX_META) return fail(archive, "metadata.json is too large.")
                val meta = JSONObject(zip.getInputStream(metaEntry).bufferedReader().use { it.readText() })

                val ticks = meta.optInt("totalTicks", 0)
                val r = Replay(
                    id,
                    meta.optString("name", "").ifBlank { displayName.substringBeforeLast('.') },
                    System.currentTimeMillis(),
                    ticks * 50L // Minecraft runs 20 ticks per second
                )
                r.source = "playback"
                r.worldName = meta.optString("worldName", "")
                r.gameVersion = meta.optString("gameVersion", "")
                r.archiveName = displayName
                r.archiveBytes = archive.length()
                r.chunkFiles = meta.optJSONObject("chunks")?.length() ?: 0

                val entries = zip.entries()
                while (entries.hasMoreElements()) {
                    val n = entries.nextElement().name
                    if (n.startsWith("resource_packs/")) {
                        val folder = n.removePrefix("resource_packs/").substringBefore('/')
                        if (folder.isNotEmpty() && folder != "index.json" && folder !in r.packFolders) {
                            r.packFolders.add(folder)
                        }
                    }
                }

                val icon = zip.getEntry("icon.png")
                if (icon != null && icon.size in 1..MAX_ICON) {
                    ReplayStore.thumbFile(ctx, id).outputStream().use { o ->
                        zip.getInputStream(icon).copyTo(o)
                    }
                    r.thumbnail = true
                }

                ReplayStore.save(ctx, r)
                return Result(r, null)
            }
        } catch (e: Exception) {
            archive.delete()
            return Result(null, "Could not read that file: " + (e.message ?: "unknown error"))
        }
    }

    /** Imports a recording made by the Replay Recorder module (a .json file). */
    fun importRecordingJson(ctx: Context, uri: Uri, displayName: String): Result {
        return try {
            val text = ctx.contentResolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
            val o = JSONObject(text)
            o.put("id", System.currentTimeMillis().toString())
            val r = Replay.fromJson(o)
            r.archiveName = displayName
            ReplayStore.save(ctx, r)
            Result(r, null)
        } catch (e: Exception) {
            Result(null, "That is not a replay recording: " + (e.message ?: "unknown error"))
        }
    }

    private fun fail(archive: File, msg: String): Result {
        archive.delete()
        return Result(null, msg)
    }

    /** Maps Playback's interpolation numbers (0 Smooth, 1 Linear, 2 EaseIn, 3 EaseOut, 4 EaseInOut, 5 Hold...). */
    private fun easingFor(type: Int): String = when (type) {
        1 -> "linear"
        2 -> "ease_in"
        3 -> "ease_out"
        5 -> "hold"
        else -> "ease_in_out"
    }

    /** Reads a Playback editor project (.json) and returns the first camera track's keyframes. */
    fun readCameraPath(json: String): List<Keyframe> {
        val doc = JSONObject(json)
        val scenes = doc.optJSONArray("scenes") ?: return emptyList()
        for (s in 0 until scenes.length()) {
            val cams = scenes.getJSONObject(s).optJSONArray("cameras") ?: continue
            for (c in 0 until cams.length()) {
                val keys = cams.getJSONObject(c).optJSONArray("keys") ?: continue
                val out = mutableListOf<Keyframe>()
                for (k in 0 until keys.length()) {
                    val e = keys.getJSONObject(k)
                    val pos = e.optJSONObject("position") ?: continue
                    out.add(
                        Keyframe(
                            e.optInt("tick", 0) * 50L,
                            pos.optDouble("x", 0.0).toFloat(),
                            pos.optDouble("z", 0.0).toFloat(),
                            e.optDouble("yaw", 0.0).toFloat(),
                            easingFor(e.optInt("interpolationType", 0)),
                            pos.optDouble("y", 80.0).toFloat(),
                            e.optDouble("pitch", 0.0).toFloat(),
                            e.optDouble("fov", 70.0).toFloat()
                        )
                    )
                }
                if (out.isNotEmpty()) return out.sortedBy { it.timeMs }
            }
        }
        return emptyList()
    }
}
