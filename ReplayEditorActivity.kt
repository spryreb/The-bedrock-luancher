package com.example.bedrocklauncher

import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.*
import kotlin.math.atan2
import kotlin.math.hypot

enum class Mode { EDIT, SPECTATE, FIRST_PERSON, VIEW }

/** Position [x, z] of a recorded player at the given time, or null if nothing was recorded. */
fun posAt(t: Track, ms: Long): FloatArray? {
    val p = t.points
    if (p.isEmpty()) return null
    if (ms <= p.first()[0]) return floatArrayOf(p.first()[1].toFloat(), p.first()[3].toFloat())
    if (ms >= p.last()[0]) return floatArrayOf(p.last()[1].toFloat(), p.last()[3].toFloat())
    var i = 0
    while (i < p.size - 1 && p[i + 1][0] < ms) i++
    val a = p[i]
    val b = p[i + 1]
    val f = ((ms - a[0]) / (b[0] - a[0])).toFloat()
    return floatArrayOf((a[1] + (b[1] - a[1]) * f).toFloat(), (a[3] + (b[3] - a[3]) * f).toFloat())
}

/** The direction (yaw in degrees) a recorded player is looking at the given time, if the recording has it. */
fun yawAt(t: Track, ms: Long): Float? {
    val p = t.points
    if (p.isEmpty() || p.first().size < 5) return null
    if (ms <= p.first()[0]) return p.first()[4].toFloat()
    if (ms >= p.last()[0]) return p.last()[4].toFloat()
    var i = 0
    while (i < p.size - 1 && p[i + 1][0] < ms) i++
    val a = p[i]
    val b = p[i + 1]
    if (a.size < 5 || b.size < 5) return null
    val f = ((ms - a[0]) / (b[0] - a[0])).toFloat()
    val d = (((b[4] - a[4]) % 360.0) + 540.0) % 360.0 - 180.0
    return (a[4] + d * f).toFloat()
}

class JoystickView(ctx: Context) : View(ctx) {
    var dx = 0f
    var dy = 0f
    private var kx = 0f
    private var ky = 0f
    private val basePaint = Paint().apply { color = 0x33FFFFFF; isAntiAlias = true }
    private val knobPaint = Paint().apply { color = 0x66FFFFFF; isAntiAlias = true }

    override fun onMeasure(w: Int, h: Int) {
        setMeasuredDimension(context.dp(120), context.dp(120))
    }

    override fun onDraw(c: Canvas) {
        val r = width / 2f
        c.drawCircle(r, r, r, basePaint)
        c.drawCircle(r + kx, r + ky, r / 2.2f, knobPaint)
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        val r = width / 2f
        when (e.action) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                var x = e.x - r
                var y = e.y - r
                val len = hypot(x, y)
                val max = r * 0.6f
                if (len > max) { x = x / len * max; y = y / len * max }
                kx = x; ky = y
                dx = x / max; dy = y / max
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                kx = 0f; ky = 0f; dx = 0f; dy = 0f
                invalidate()
            }
        }
        return true
    }
}

class PreviewView(ctx: Context) : View(ctx) {
    var replay: Replay? = null
    var timeMs = 0L
    var camX = 0f
    var camZ = 0f
    var camYaw = 0f
    var mode = Mode.EDIT
    var showCamera = false
    var followName: String? = null
    var onPlayerTap: ((String) -> Unit)? = null

    private val scale = ctx.dp(1) * 6f
    private val gridPaint = Paint().apply { color = 0x2AFFFFFF; strokeWidth = 1f }
    private val fill = Paint().apply { isAntiAlias = true }
    private val line = Paint().apply {
        isAntiAlias = true; strokeWidth = ctx.dp(2).toFloat(); color = 0xFFFFB300.toInt()
    }
    private val label = Paint().apply {
        isAntiAlias = true; color = 0xFFFFFFFF.toInt(); textSize = ctx.dp(13).toFloat(); textAlign = Paint.Align.CENTER
    }

    private fun center(): FloatArray {
        val r = replay
        val n = followName
        if (mode == Mode.FIRST_PERSON && n != null && r != null) {
            val t = r.tracks.firstOrNull { it.player == n }
            val p = if (t != null) posAt(t, timeMs) else null
            if (p != null) return p
        }
        return floatArrayOf(camX, camZ)
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val ctr = center()
        val cx = ctr[0]
        val cz = ctr[1]
        c.drawColor(0xFF0E1A12.toInt())

        var gx = Math.floor(((cx - w / 2f / scale) / 16f).toDouble()).toInt() * 16
        while (gx <= cx + w / 2f / scale) {
            val sx = w / 2f + (gx - cx) * scale
            c.drawLine(sx, 0f, sx, h, gridPaint)
            gx += 16
        }
        var gz = Math.floor(((cz - h / 2f / scale) / 16f).toDouble()).toInt() * 16
        while (gz <= cz + h / 2f / scale) {
            val sy = h / 2f + (gz - cz) * scale
            c.drawLine(0f, sy, w, sy, gridPaint)
            gz += 16
        }

        // camera path
        val ks = replay?.keyframes?.sortedBy { it.timeMs } ?: emptyList()
        var px = 0f
        var py = 0f
        ks.forEachIndexed { i, k ->
            val sx = w / 2f + (k.x - cx) * scale
            val sy = h / 2f + (k.z - cz) * scale
            if (i > 0) c.drawLine(px, py, sx, sy, line)
            fill.color = 0xFFFFB300.toInt()
            c.drawCircle(sx, sy, context.dp(5).toFloat(), fill)
            px = sx; py = sy
        }

        // recorded players (and mobs, drawn as small grey dots)
        replay?.tracks?.forEach { t ->
            val p = posAt(t, timeMs) ?: return@forEach
            val sx = w / 2f + (p[0] - cx) * scale
            val sy = h / 2f + (p[1] - cz) * scale
            if (t.player.startsWith("mob_")) {
                fill.color = 0x99AAAAAA.toInt()
                c.drawCircle(sx, sy, context.dp(4).toFloat(), fill)
                return@forEach
            }
            val chosen = mode == Mode.FIRST_PERSON && t.player == followName
            fill.color = if (chosen) 0xFF4CAF50.toInt() else 0xFF42A5F5.toInt()
            c.drawCircle(sx, sy, context.dp(9).toFloat(), fill)
            // which way the player is looking (yaw 0 = south, 90 = west)
            val yaw = yawAt(t, timeMs)
            if (yaw != null) {
                val rad = Math.toRadians(yaw.toDouble())
                val len = context.dp(18).toFloat()
                c.drawLine(
                    sx, sy,
                    sx + (-Math.sin(rad) * len).toFloat(),
                    sy + (Math.cos(rad) * len).toFloat(), line
                )
            }
            c.drawText(t.player, sx, sy - context.dp(14), label)
            if (replay?.isSpeaking(t.player, timeMs) == true) {
                val ipx = context.dp(2).toFloat()
                PixelIcons.drawSpeaker(
                    c, sx + label.measureText(t.player) / 2f + context.dp(6),
                    sy - context.dp(14) - ipx * 8f, ipx, 0xFF4CD964.toInt()
                )
            }
        }

        // camera
        if (showCamera && mode != Mode.FIRST_PERSON) {
            val sx = w / 2f + (camX - cx) * scale
            val sy = h / 2f + (camZ - cz) * scale
            val d = context.dp(7).toFloat()
            fill.color = 0xFFEF5350.toInt()
            c.drawRect(sx - d, sy - d, sx + d, sy + d, fill)
            val rad = Math.toRadians(camYaw.toDouble())
            c.drawLine(
                sx, sy,
                sx + (Math.cos(rad) * context.dp(18)).toFloat(),
                sy + (Math.sin(rad) * context.dp(18)).toFloat(), line
            )
        }

        // crosshair for first person / view
        if (mode == Mode.FIRST_PERSON || mode == Mode.VIEW) {
            fill.color = 0xAAFFFFFF.toInt()
            val s = context.dp(8).toFloat()
            c.drawRect(w / 2f - s, h / 2f - 1f, w / 2f + s, h / 2f + 1f, fill)
            c.drawRect(w / 2f - 1f, h / 2f - s, w / 2f + 1f, h / 2f + s, fill)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (e.action == MotionEvent.ACTION_DOWN) return true
        if (e.action == MotionEvent.ACTION_UP && mode == Mode.FIRST_PERSON) {
            val ctr = center()
            var best: String? = null
            var bestD = context.dp(32).toFloat()
            replay?.tracks?.forEach { t ->
                if (t.player.startsWith("mob_")) return@forEach
                val p = posAt(t, timeMs) ?: return@forEach
                val sx = width / 2f + (p[0] - ctr[0]) * scale
                val sy = height / 2f + (p[1] - ctr[1]) * scale
                val d = hypot(e.x - sx, e.y - sy)
                if (d < bestD) { bestD = d; best = t.player }
            }
            best?.let { onPlayerTap?.invoke(it) }
        }
        return true
    }
}

class ReplayEditorActivity : Activity() {
    private lateinit var replay: Replay
    private lateinit var preview: PreviewView
    private lateinit var joystick: JoystickView
    private lateinit var seek: SeekBar
    private lateinit var timeText: TextView
    private lateinit var playBtn: Button
    private lateinit var modeText: TextView
    private lateinit var inventoryPanel: TextView
    private lateinit var packsPanel: TextView
    private val handler = Handler(Looper.getMainLooper())
    private var playing = false
    private var timeMs = 0L
    private var mode = Mode.EDIT
    private var speed = 1f
    private var easing = "ease_in_out"
    private lateinit var speedBtn: Button
    private lateinit var easingBtn: Button

    private val tick = object : Runnable {
        override fun run() {
            if (playing) {
                timeMs += (33 * speed).toLong()
                if (timeMs >= timelineLen()) {
                    timeMs = timelineLen(); playing = false; playBtn.text = "Start"
                }
                seek.progress = timeMs.toInt()
            }
            if (mode == Mode.SPECTATE) {
                preview.camX += joystick.dx * 0.6f
                preview.camZ += joystick.dy * 0.6f
                if (joystick.dx != 0f || joystick.dy != 0f) {
                    preview.camYaw = Math.toDegrees(atan2(joystick.dy.toDouble(), joystick.dx.toDouble())).toFloat()
                }
            }
            if (mode == Mode.VIEW) {
                replay.cameraAt(timeMs)?.let { preview.camX = it[0]; preview.camZ = it[1]; preview.camYaw = it[2] }
            }
            preview.timeMs = timeMs
            val packs = replay.packsAt(timeMs)
            val talking = replay.speakingAt(timeMs)
            packsPanel.text = "Resource packs: " + (if (packs.isEmpty()) "none recorded" else packs.joinToString(", ")) +
                    (if (talking.isEmpty()) "" else "\nTalking: " + talking.joinToString(", "))
            timeText.text = fmtTime(timeMs) + " / " + fmtTime(timelineLen())
            preview.invalidate()
            handler.postDelayed(this, 33)
        }
    }

    private fun timelineLen(): Long =
        maxOf(replay.durationMs, replay.keyframes.maxOfOrNull { it.timeMs } ?: 0L, 1000L)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val id = intent.getStringExtra("id")
        val loaded = if (id == null) null else ReplayStore.load(this, id)
        if (loaded == null) { finish(); return }
        replay = loaded

        val root = FrameLayout(this).apply { setBackgroundColor(0xFF0E1A12.toInt()) }

        preview = PreviewView(this)
        preview.replay = replay
        preview.showCamera = replay.hasCamera
        val starts = replay.tracks.filter { !it.player.startsWith("mob_") }.mapNotNull { posAt(it, 0) }
        if (starts.isNotEmpty()) {
            preview.camX = starts.map { it[0] }.average().toFloat()
            preview.camZ = starts.map { it[1] }.average().toFloat()
        }
        preview.onPlayerTap = { name -> followPlayer(name) }
        root.addView(preview, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        // ---- left sidebar ----
        val side = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xCC1C1F24.toInt())
            setPadding(dp(10), dp(12), dp(10), dp(12))
        }
        side.addView(TextView(this).apply {
            text = replay.name; setTextColor(0xFFFFFFFF.toInt()); textSize = 15f
        })
        modeText = TextView(this).apply {
            text = "Edit mode"; setTextColor(0xFFBBBBBB.toInt()); textSize = 12f
            setPadding(0, dp(4), 0, dp(8))
        }
        side.addView(modeText)
        side.addView(sideBtn("Go spectate") { setMode(Mode.SPECTATE) })
        side.addView(sideBtn("First person") { setMode(Mode.FIRST_PERSON) })
        side.addView(sideBtn("Players") { showPlayerMenu() })
        side.addView(sideBtn("Add camera") { addCamera() })
        side.addView(sideBtn("Save") {
            ReplayStore.save(this, replay)
            Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show()
        })
        side.addView(sideBtn("View") { setMode(Mode.VIEW) })
        side.addView(sideBtn("Back") { finish() })
        root.addView(side, FrameLayout.LayoutParams(dp(150), MATCH_PARENT, Gravity.START))

        // ---- bottom bar ----
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundColor(0xCC1C1F24.toInt())
            setPadding(dp(10), dp(6), dp(10), dp(6))
        }
        playBtn = Button(this).apply {
            text = "Start"; isAllCaps = false; setTextColor(0xFFFFFFFF.toInt())
            background = roundBg(0xFFCC1F1F.toInt(), dp(8).toFloat())
            setOnClickListener {
                playing = !playing
                text = if (playing) "Pause" else "Start"
                if (playing && timeMs >= timelineLen()) timeMs = 0
            }
        }
        bar.addView(playBtn, LinearLayout.LayoutParams(dp(90), dp(40)))
        seek = SeekBar(this).apply {
            max = timelineLen().toInt()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) timeMs = p.toLong()
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        bar.addView(seek, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        timeText = TextView(this).apply {
            setTextColor(0xFFFFFFFF.toInt()); textSize = 13f; setPadding(dp(8), 0, dp(8), 0)
        }
        bar.addView(timeText)
        val kfBtn = Button(this).apply {
            text = "+ Keyframe"; isAllCaps = false; setTextColor(0xFFFFFFFF.toInt())
            background = roundBg(0xFF2A2E35.toInt(), dp(8).toFloat())
            setOnClickListener { addKeyframe() }
        }
        bar.addView(kfBtn, LinearLayout.LayoutParams(WRAP_CONTENT, dp(40)))
        root.addView(bar, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply {
            leftMargin = dp(150)
        })

        // ---- playback controls row (back/forward, speed, easing) ----
        val ctl = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), dp(4), dp(10), dp(4))
        }
        ctl.addView(chip("-10s") { seekBy(-10000) })
        ctl.addView(chip("-5s") { seekBy(-5000) })
        ctl.addView(chip("+5s") { seekBy(5000) })
        ctl.addView(chip("+15s") { seekBy(15000) })
        speedBtn = chip("1x") { cycleSpeed() }
        ctl.addView(speedBtn)
        easingBtn = chip("Ease in+out") { cycleEasing() }
        ctl.addView(easingBtn)
        root.addView(ctl, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM).apply {
            leftMargin = dp(150)
            bottomMargin = dp(58)
        })

        // ---- joystick (spectate only) ----
        joystick = JoystickView(this).apply { visibility = View.GONE }
        root.addView(joystick, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.START).apply {
            setMargins(dp(170), 0, 0, dp(80))
        })

        // ---- inventory panel (first person only) ----
        inventoryPanel = TextView(this).apply {
            setTextColor(0xFFFFFFFF.toInt()); textSize = 14f
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = roundBg(0xCC1C1F24.toInt(), dp(12).toFloat())
            visibility = View.GONE
        }
        root.addView(inventoryPanel, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
            setMargins(0, dp(12), dp(12), 0)
        })

        packsPanel = TextView(this).apply {
            setTextColor(0xFFFFFFFF.toInt()); textSize = 13f
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = roundBg(0xCC1C1F24.toInt(), dp(10).toFloat())
        }
        root.addView(packsPanel, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
            setMargins(dp(160), dp(12), 0, 0)
        })

        if (replay.tracks.isEmpty()) {
            Toast.makeText(
                this,
                "No player data was recorded. The game-side module has to feed positions into Recorder.feed().",
                Toast.LENGTH_LONG
            ).show()
        }

        root.bounceText()
        setContentView(root)
        handler.post(tick)
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        super.onDestroy()
    }

    private fun sideBtn(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; setTextColor(0xFFFFFFFF.toInt()); textSize = 14f
        background = roundBg(0xFF2A2E35.toInt(), dp(8).toFloat())
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, dp(42)).apply { topMargin = dp(8) }
        bounceOnPress()
        setOnClickListener { onClick() }
    }

    private fun setMode(m: Mode) {
        mode = m
        preview.mode = m
        joystick.visibility = if (m == Mode.SPECTATE) View.VISIBLE else View.GONE
        inventoryPanel.visibility = if (m == Mode.FIRST_PERSON) View.VISIBLE else View.GONE
        if (m != Mode.FIRST_PERSON) preview.followName = null
        when (m) {
            Mode.SPECTATE -> modeText.text = "Spectating: move with the joystick"
            Mode.FIRST_PERSON -> {
                modeText.text = "First person: tap a player"
                inventoryPanel.text = "Tap a player to enter them"
            }
            Mode.VIEW -> {
                modeText.text = "Viewing the full replay"
                timeMs = 0; playing = true; playBtn.text = "Pause"
            }
            Mode.EDIT -> modeText.text = "Edit mode"
        }
    }

    private fun followPlayer(name: String) {
        preview.followName = name
        val t = replay.tracks.firstOrNull { it.player == name }
        val inv = t?.inventory.orEmpty()
        inventoryPanel.text = name + "\n" +
                (if (inv.isEmpty()) "No inventory data recorded" else inv.joinToString("\n"))
    }

    private fun chip(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; setTextColor(0xFFFFFFFF.toInt()); textSize = 12f
        background = roundBg(0xCC2A2E35.toInt(), dp(10).toFloat())
        setPadding(dp(10), 0, dp(10), 0)
        minimumWidth = 0
        minWidth = 0
        layoutParams = LinearLayout.LayoutParams(WRAP_CONTENT, dp(34)).apply { rightMargin = dp(6) }
        bounceOnPress()
        setOnClickListener { onClick() }
    }

    private fun seekBy(deltaMs: Long) {
        timeMs = (timeMs + deltaMs).coerceIn(0L, timelineLen())
        seek.progress = timeMs.toInt()
    }

    private fun cycleSpeed() {
        val steps = listOf(0.25f, 0.5f, 1f, 2f, 4f)
        speed = steps[(steps.indexOf(speed) + 1) % steps.size]
        speedBtn.text = (if (speed < 1f) speed.toString() else speed.toInt().toString()) + "x"
    }

    private fun cycleEasing() {
        val kinds = listOf("linear", "ease_in", "ease_out", "ease_in_out", "hold")
        easing = kinds[(kinds.indexOf(easing) + 1) % kinds.size]
        easingBtn.text = when (easing) {
            "linear" -> "Linear"
            "ease_in" -> "Ease in"
            "ease_out" -> "Ease out"
            "ease_in_out" -> "Ease in+out"
            else -> "Hold"
        }
        Toast.makeText(this, "New keyframes use: " + easingBtn.text, Toast.LENGTH_SHORT).show()
    }

    /** Like the replay docs' player menu: search recorded players, teleport the camera to one. */
    private fun showPlayerMenu() {
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), 0)
        }
        val search = EditText(this).apply { hint = "Search players"; isSingleLine = true }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        lateinit var dialog: android.app.AlertDialog

        fun fill(q: String) {
            list.removeAllViews()
            val shown = replay.tracks.filter { !it.player.startsWith("mob_") && posAt(it, timeMs) != null && it.player.contains(q, ignoreCase = true) }
            if (shown.isEmpty()) {
                list.addView(TextView(this).apply { text = "No recorded players here"; setPadding(0, dp(12), 0, dp(12)) })
            }
            shown.forEach { t ->
                list.addView(Button(this).apply {
                    text = "Teleport to " + t.player
                    isAllCaps = false
                    setOnClickListener {
                        val p = posAt(t, timeMs)
                        if (p != null) { preview.camX = p[0]; preview.camZ = p[1] }
                        setMode(Mode.SPECTATE)
                        dialog.dismiss()
                    }
                })
            }
        }

        search.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
            override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) { fill(s?.toString() ?: "") }
            override fun afterTextChanged(s: android.text.Editable?) {}
        })
        col.addView(search)
        col.addView(ScrollView(this).apply { addView(list) })
        fill("")

        dialog = android.app.AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Dialog_Alert)
            .setTitle("Recorded players")
            .setView(col)
            .setNegativeButton("Close", null)
            .create()
        dialog.show()
    }

    private fun addCamera() {
        replay.hasCamera = true
        preview.showCamera = true
        Toast.makeText(this, "Camera added. Move it with Go spectate, then tap + Keyframe", Toast.LENGTH_LONG).show()
    }

    private fun addKeyframe() {
        if (!replay.hasCamera) {
            Toast.makeText(this, "Add a camera first", Toast.LENGTH_SHORT).show()
            return
        }
        replay.keyframes.removeAll { it.timeMs == timeMs }
        replay.keyframes.add(Keyframe(timeMs, preview.camX, preview.camZ, preview.camYaw, easing))
        replay.keyframes.sortBy { it.timeMs }
        Toast.makeText(this, "Keyframe added at " + fmtTime(timeMs), Toast.LENGTH_SHORT).show()
    }
}
