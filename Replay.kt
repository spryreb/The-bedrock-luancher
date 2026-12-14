package com.example.bedrocklauncher

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

fun fmtTime(ms: Long): String = String.format("%d:%02d", ms / 60000, (ms / 1000) % 60)

data class Keyframe(val timeMs: Long, val x: Float, val z: Float, val yaw: Float)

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
    var hasCamera = false

    fun cameraAt(ms: Long): FloatArray? {
        if (keyframes.isEmpty()) return null
        val k = keyframes.sortedBy { it.timeMs }
        if (ms <= k.first().timeMs) return floatArrayOf(k.first().x, k.first().z, k.first().yaw)
        if (ms >= k.last().timeMs) return floatArrayOf(k.last().x, k.last().z, k.last().yaw)
        var i = 0
        while (i < k.size - 1 && k[i + 1].timeMs < ms) i++
        val a = k[i]
        val b = k[i + 1]
        val f = (ms - a.timeMs).toFloat() / (b.timeMs - a.timeMs).toFloat()
        return floatArrayOf(a.x + (b.x - a.x) * f, a.z + (b.z - a.z) * f, a.yaw + (b.yaw - a.yaw) * f)
    }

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
            k.put(ko)
        }
        o.put("keyframes", k)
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
                    Keyframe(ko.getLong("t"), ko.getDouble("x").toFloat(), ko.getDouble("z").toFloat(), ko.getDouble("yaw").toFloat())
                )
            }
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

    fun delete(ctx: Context, id: String) {
        File(dir(ctx), "$id.json").delete()
    }

    fun exportTo(ctx: Context, r: Replay, out: Uri) {
        ctx.contentResolver.openOutputStream(out)!!.use { it.write(r.toJson().toString(2).toByteArray()) }
    }
}

/**
 * Records what happens in the world. The launcher only controls start/stop.
 * The game-side module must call Recorder.feed() with real player positions.
 */
object Recorder {
    private var startMs = 0L
    private var tracks = mutableMapOf<String, Track>()

    var recording = false
        private set

    fun start() {
        startMs = System.currentTimeMillis()
        tracks = mutableMapOf()
        recording = true
    }

    fun feed(player: String, x: Double, y: Double, z: Double) {
        if (!recording) return
        val t = System.currentTimeMillis() - startMs
        tracks.getOrPut(player) { Track(player) }.points.add(doubleArrayOf(t.toDouble(), x, y, z))
    }

    fun stop(ctx: Context): Replay? {
        if (!recording) return null
        recording = false
        val now = System.currentTimeMillis()
        val label = java.text.SimpleDateFormat("MMM d HH:mm", java.util.Locale.getDefault()).format(java.util.Date(now))
        val r = Replay(now.toString(), "Replay $label", now, now - startMs)
        r.tracks.addAll(tracks.values)
        ReplayStore.save(ctx, r)
        return r
    }
}
