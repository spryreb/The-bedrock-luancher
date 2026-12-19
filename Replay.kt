package com.example.bedrocklauncher

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

fun fmtTime(ms: Long): String = String.format("%d:%02d", ms / 60000, (ms / 1000) % 60)

/** Easing curves from the replay docs: linear, ease in, ease out, ease in+out, hold. */
fun ease(kind: String, t: Float): Float = when (kind) {
    "linear" -> t
    "ease_in" -> t * t * t
    "ease_out" -> 1f - (1f - t) * (1f - t) * (1f - t)
    "ease_in_out" -> if (t < 0.5f) 4f * t * t * t else 1f - Math.pow(-2.0 * t + 2.0, 3.0).toFloat() / 2f
    "hold" -> 0f
    else -> t
}

data class Keyframe(
    val timeMs: Long, val x: Float, val z: Float, val yaw: Float,
    val easing: String = "ease_in_out",
    // only set for camera paths imported from a Playback project (full 3D pose)
    val y: Float? = null, val pitch: Float? = null, val fov: Float? = null
)

/** The resource packs the main user had active from this moment on. */
data class PackEvent(val timeMs: Long, val packs: List<String>)

/** A player started or stopped talking in voice chat. */
data class VoiceEvent(val timeMs: Long, val player: String, val speaking: Boolean)

/** A block that was visible in the world while recording. */
data class BlockEntry(val x: Int, val y: Int, val z: Int, val id: String)

class Track(val player: String) {
    /** Each point is [timeMs, x, y, z] */
    val points = mutableListOf<DoubleArray>()
    val inventory = mutableListOf<String>()
}

class Replay(
    val id: String,
    var name: String,
    val createdAt: Long,
    var durationMs: Long
) {
    val tracks = mutableListOf<Track>()
    val keyframes = mutableListOf<Keyframe>()
    val packEvents = mutableListOf<PackEvent>()
    val voiceEvents = mutableListOf<VoiceEvent>()
    val blocks = mutableListOf<BlockEntry>()
    var hasCamera = false

    // set when the replay was imported from a Playback (.playback) file made on a PC
    var source = "recorded"
    var worldName = ""
    var gameVersion = ""
    var archiveName = ""
    var archiveBytes = 0L
    var chunkFiles = 0
    var thumbnail = false
    val packFolders = mutableListOf<String>()

    fun cameraAt(ms: Long): FloatArray? {
        if (keyframes.isEmpty()) return null
        val k = keyframes.sortedBy { it.timeMs }
        if (ms <= k.first().timeMs) return floatArrayOf(k.first().x, k.first().z, k.first().yaw)
        if (ms >= k.last().timeMs) return floatArrayOf(k.last().x, k.last().z, k.last().yaw)
        var i = 0
        while (i < k.size - 1 && k[i + 1].timeMs < ms) i++
        val a = k[i]
        val b = k[i + 1]
        val t = ease(a.easing, (ms - a.timeMs).toFloat() / (b.timeMs - a.timeMs).toFloat())
        // turn the short way round (350 -> 10 passes through 0, not backwards through 340)
        val dyaw = (((b.yaw - a.yaw) % 360f) + 540f) % 360f - 180f
        return floatArrayOf(a.x + (b.x - a.x) * t, a.z + (b.z - a.z) * t, a.yaw + dyaw * t)
    }

    /** Resource packs that were active at the given time. */
    fun packsAt(ms: Long): List<String> =
        packEvents.filter { it.timeMs <= ms }.maxByOrNull { it.timeMs }?.packs ?: emptyList()

    fun isSpeaking(player: String, ms: Long): Boolean =
        voiceEvents.filter { it.player == player && it.timeMs <= ms }.maxByOrNull { it.timeMs }?.speaking == true

    fun speakingAt(ms: Long): List<String> =
        voiceEvents.map { it.player }.distinct().filter { isSpeaking(it, ms) }

    fun toJson(): JSONObject {
        val o = JSONObject()
        o.put("id", id)
        o.put("name", name)
        o.put("createdAt", createdAt)
        o.put("durationMs", durationMs)
        o.put("hasCamera", hasCamera)
        val t = JSONArray()
        tracks.forEach { tr ->
            val to = JSONObject()
            to.put("player", tr.player)
            val pts = JSONArray()
            tr.points.forEach { p ->
                val a = JSONArray()
                p.forEach { v -> a.put(v) }
                pts.put(a)
            }
            to.put("points", pts)
            val inv = JSONArray()
            tr.inventory.forEach { s -> inv.put(s) }
            to.put("inventory", inv)
            t.put(to)
        }
        o.put("tracks", t)
        val k = JSONArray()
        keyframes.forEach { kf ->
            val ko = JSONObject()
            ko.put("t", kf.timeMs)
            ko.put("x", kf.x.toDouble())
            ko.put("z", kf.z.toDouble())
            ko.put("yaw", kf.yaw.toDouble())
            ko.put("easing", kf.easing)
            kf.y?.let { ko.put("y", it.toDouble()) }
            kf.pitch?.let { ko.put("pitch", it.toDouble()) }
            kf.fov?.let { ko.put("fov", it.toDouble()) }
            k.put(ko)
        }
        o.put("keyframes", k)
        val pk = JSONArray()
        packEvents.forEach { e ->
            val po = JSONObject()
            po.put("t", e.timeMs)
            val names = JSONArray()
            e.packs.forEach { n -> names.put(n) }
            po.put("packs", names)
            pk.put(po)
        }
        o.put("resourcePacks", pk)
        val vc = JSONArray()
        voiceEvents.forEach { e ->
            val vo = JSONObject()
            vo.put("t", e.timeMs)
            vo.put("p", e.player)
            vo.put("s", e.speaking)
            vc.put(vo)
        }
        o.put("voice", vc)
        val bl = JSONArray()
        blocks.forEach { b ->
            val a = JSONArray()
            a.put(b.x); a.put(b.y); a.put(b.z); a.put(b.id)
            bl.put(a)
        }
        o.put("blocks", bl)
        o.put("source", source)
        o.put("worldName", worldName)
        o.put("gameVersion", gameVersion)
        o.put("archiveName", archiveName)
        o.put("archiveBytes", archiveBytes)
        o.put("chunkFiles", chunkFiles)
        o.put("thumbnail", thumbnail)
        o.put("packFolders", JSONArray(packFolders))
        return o
    }

    companion object {
        fun fromJson(o: JSONObject): Replay {
            val r = Replay(o.getString("id"), o.getString("name"), o.getLong("createdAt"), o.getLong("durationMs"))
            r.hasCamera = o.optBoolean("hasCamera", false)
            val t = o.optJSONArray("tracks") ?: JSONArray()
            for (i in 0 until t.length()) {
                val to = t.getJSONObject(i)
                val tr = Track(to.getString("player"))
                val pts = to.optJSONArray("points") ?: JSONArray()
                for (j in 0 until pts.length()) {
                    val a = pts.getJSONArray(j)
                    tr.points.add(DoubleArray(a.length()) { idx -> a.getDouble(idx) })
                }
                val inv = to.optJSONArray("inventory") ?: JSONArray()
                for (j in 0 until inv.length()) tr.inventory.add(inv.getString(j))
                r.tracks.add(tr)
            }
            val k = o.optJSONArray("keyframes") ?: JSONArray()
            for (i in 0 until k.length()) {
                val ko = k.getJSONObject(i)
                r.keyframes.add(
                    Keyframe(ko.getLong("t"), ko.getDouble("x").toFloat(), ko.getDouble("z").toFloat(), ko.getDouble("yaw").toFloat(), ko.optString("easing", "ease_in_out"),
                    if (ko.has("y")) ko.getDouble("y").toFloat() else null,
                    if (ko.has("pitch")) ko.getDouble("pitch").toFloat() else null,
                    if (ko.has("fov")) ko.getDouble("fov").toFloat() else null)
                )
            }
            val pk = o.optJSONArray("resourcePacks") ?: JSONArray()
            for (i in 0 until pk.length()) {
                val po = pk.getJSONObject(i)
                val names = po.optJSONArray("packs") ?: JSONArray()
                r.packEvents.add(PackEvent(po.getLong("t"), List(names.length()) { idx -> names.getString(idx) }))
            }
            val vc = o.optJSONArray("voice") ?: JSONArray()
            for (i in 0 until vc.length()) {
                val vo = vc.getJSONObject(i)
                r.voiceEvents.add(VoiceEvent(vo.getLong("t"), vo.getString("p"), vo.getBoolean("s")))
            }
            val bl = o.optJSONArray("blocks") ?: JSONArray()
            for (i in 0 until bl.length()) {
                val a = bl.getJSONArray(i)
                r.blocks.add(BlockEntry(a.getInt(0), a.getInt(1), a.getInt(2), a.getString(3)))
            }
            r.source = o.optString("source", "recorded")
            r.worldName = o.optString("worldName", "")
            r.gameVersion = o.optString("gameVersion", "")
            r.archiveName = o.optString("archiveName", "")
            r.archiveBytes = o.optLong("archiveBytes", 0L)
            r.chunkFiles = o.optInt("chunkFiles", 0)
            r.thumbnail = o.optBoolean("thumbnail", false)
            val pf = o.optJSONArray("packFolders") ?: JSONArray()
            for (i in 0 until pf.length()) r.packFolders.add(pf.getString(i))
            return r
        }
    }
}

object ReplayStore {
    private fun dir(ctx: Context): File = File(ctx.filesDir, "replays").apply { mkdirs() }

    fun list(ctx: Context): List<Replay> =
        dir(ctx).listFiles().orEmpty()
            .filter { it.extension == "json" }
            .mapNotNull { f -> try { Replay.fromJson(JSONObject(f.readText())) } catch (e: Exception) { null } }
            .sortedByDescending { it.createdAt }

    fun load(ctx: Context, id: String): Replay? = try {
        Replay.fromJson(JSONObject(File(dir(ctx), "$id.json").readText()))
    } catch (e: Exception) { null }

    fun save(ctx: Context, r: Replay) {
        File(dir(ctx), r.id + ".json").writeText(r.toJson().toString())
    }

    fun dirPath(ctx: Context): File = dir(ctx)
    fun archiveFile(ctx: Context, id: String): File = File(dir(ctx), "$id.playback")
    fun thumbFile(ctx: Context, id: String): File = File(dir(ctx), "$id.png")

    fun sizeOf(ctx: Context, id: String): Long = File(dir(ctx), "$id.json").length()

    fun delete(ctx: Context, id: String) {
        File(dir(ctx), "$id.json").delete()
        File(dir(ctx), "$id.playback").delete()
        File(dir(ctx), "$id.png").delete()
    }

    fun exportTo(ctx: Context, r: Replay, out: Uri) {
        if (r.source == "playback") {
            // give back the original .playback file untouched
            ctx.contentResolver.openOutputStream(out)!!.use { o -> archiveFile(ctx, r.id).inputStream().use { it.copyTo(o) } }
            return
        }
        ctx.contentResolver.openOutputStream(out)!!.use { it.write(r.toJson().toString(2).toByteArray()) }
    }
}

/**
 * Records what happens in the world. The launcher controls start/stop and
 * stores the data; the game-side module has to call feed(), setResourcePacks()
 * and (through VoiceState) voice() with real game data.
 */
object Recorder {
    private var startMs = 0L
    private var tracks = mutableMapOf<String, Track>()
    private var packEvents = mutableListOf<PackEvent>()
    private var voiceEvents = mutableListOf<VoiceEvent>()
    private var blocks = mutableListOf<BlockEntry>()
    private var currentPacks: List<String> = emptyList()

    var recording = false
        private set

    private fun now() = System.currentTimeMillis() - startMs

    fun elapsedMs(): Long = if (recording) now() else 0L

    fun start() {
        startMs = System.currentTimeMillis()
        tracks = mutableMapOf()
        packEvents = mutableListOf()
        voiceEvents = mutableListOf()
        blocks = mutableListOf()
        // Remember which packs were already on when recording began
        if (currentPacks.isNotEmpty()) packEvents.add(PackEvent(0, currentPacks))
        recording = true
    }

    fun feed(player: String, x: Double, y: Double, z: Double) {
        if (!recording) return
        tracks.getOrPut(player) { Track(player) }.points.add(doubleArrayOf(now().toDouble(), x, y, z))
    }

    /** The main user's active resource packs. Call whenever they change. */
    fun setResourcePacks(names: List<String>) {
        currentPacks = names
        if (recording) packEvents.add(PackEvent(now(), names))
    }

    /** A block seen in the world. The game-side module calls this for every block it renders. */
    fun feedBlock(x: Int, y: Int, z: Int, id: String) {
        if (!recording) return
        blocks.add(BlockEntry(x, y, z, id))
    }

    fun voice(player: String, speaking: Boolean) {
        if (!recording) return
        voiceEvents.add(VoiceEvent(now(), player, speaking))
    }

    fun stop(ctx: Context): Replay? {
        if (!recording) return null
        recording = false
        val end = System.currentTimeMillis()
        val label = java.text.SimpleDateFormat("MMM d HH:mm", java.util.Locale.getDefault()).format(java.util.Date(end))
        val r = Replay(end.toString(), "Replay $label", end, end - startMs)
        r.tracks.addAll(tracks.values)
        r.packEvents.addAll(packEvents)
        r.voiceEvents.addAll(voiceEvents)
        r.blocks.addAll(blocks)
        if (r.tracks.isEmpty() && r.blocks.isEmpty()) return null // nothing to keep
        ReplayStore.save(ctx, r)
        return r
    }
}
