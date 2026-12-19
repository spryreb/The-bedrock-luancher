package com.example.bedrocklauncher

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.OvershootInterpolator
import android.widget.*
import kotlin.math.abs

class BubbleService : Service() {
    private lateinit var wm: WindowManager
    private val added = mutableListOf<View>()
    private val ui = Handler(Looper.getMainLooper())

    private lateinit var bubble: ImageView
    private lateinit var bubbleLp: WindowManager.LayoutParams
    private var menu: View? = null
    private var zoomBtn: View? = null
    private var freeLookBtn: View? = null
    private var voiceBtn: View? = null
    private var voicePanel: View? = null
    private var nameHud: LinearLayout? = null
    private var recHud: View? = null
    private var recText: TextView? = null
    private var recDotAnim: ObjectAnimator? = null
    private var recDot: View? = null
    private var recStartBtn: View? = null
    private var recStopBtn: View? = null
    private var inGroup = false
    private var shaderList: LinearLayout? = null

    private val recTick = object : Runnable {
        override fun run() {
            recText?.text = if (Recorder.recording) "REC " + fmtTime(Recorder.elapsedMs()) else "Replay ready"
            ui.postDelayed(this, 500)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startAsForeground()
        return START_NOT_STICKY
    }

    /** Runs as a microphone foreground service so voice chat keeps working while Minecraft is on screen. */
    private fun startAsForeground() {
        if (!micGranted()) return
        try {
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            val b = if (Build.VERSION.SDK_INT >= 26) {
                nm.createNotificationChannel(
                    NotificationChannel("spry", "Spry CLIENT BE", NotificationManager.IMPORTANCE_LOW)
                )
                Notification.Builder(this, "spry")
            } else {
                Notification.Builder(this)
            }
            val n = b.setContentTitle("Spry CLIENT BE")
                .setContentText("Overlay and voice chat are running")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .build()
            if (Build.VERSION.SDK_INT >= 30) startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            else startForeground(1, n)
        } catch (e: Exception) {
            // keep running as a normal service
        }
    }

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        addBubble()
        GameHooks.fire("fps_boost_requested")
        if (GameHooks.get("replay_mod")) showReplayControls(true)
    }

    override fun onDestroy() {
        ui.removeCallbacksAndMessages(null)
        recDotAnim?.cancel()
        if (Recorder.recording) Recorder.stop(this)
        GameHooks.set("replay", false)
        VoiceState.listener = null
        VoiceNet.stop()
        ShaderStore.onChanged = null
        added.toList().forEach { removeOverlay(it) }
        super.onDestroy()
    }

    // ---------- helpers ----------
    @Suppress("DEPRECATION")
    private fun overlayType() =
        if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else WindowManager.LayoutParams.TYPE_PHONE

    private fun params(gravity: Int, x: Int, y: Int) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        overlayType(),
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT
    ).apply { this.gravity = gravity; this.x = x; this.y = y }

    /** Full-screen window that dims and (Android 12+, if the device allows it) blurs what is behind it. */
    private fun fullParams(): WindowManager.LayoutParams {
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_DIM_BEHIND,
            PixelFormat.TRANSLUCENT
        )
        lp.dimAmount = 0.3f
        if (Build.VERSION.SDK_INT >= 31) {
            lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_BLUR_BEHIND
            lp.blurBehindRadius = 40
        }
        return lp
    }

    private fun addOverlay(v: View, lp: WindowManager.LayoutParams) {
        wm.addView(v, lp); added.add(v)
    }

    private fun removeOverlay(v: View?) {
        if (v == null) return
        try { wm.removeView(v) } catch (_: Exception) {}
        added.remove(v)
    }

    private fun circleButton(label: String) = TextView(this).apply {
        text = label; setTextColor(Color.WHITE); textSize = 12f
        gravity = Gravity.CENTER
        background = circleBg(0xCCCC1F1F.toInt())
        layoutParams = FrameLayout.LayoutParams(dp(56), dp(56))
    }

    private fun panel(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        minimumWidth = dp(250)
        setPadding(dp(12), dp(10), dp(12), dp(10))
        background = roundBg(0xEE181B20.toInt(), dp(18).toFloat())
    }

    /** A module card: name on the left, gliding switch on the right. */
    private fun moduleCard(label: String, key: String, onChange: (Boolean) -> Unit): View {
        val toggle = PillToggle(this)
        toggle.toggleTo(GameHooks.get(key), false)
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(14), dp(14), dp(14))
            background = roundBg(0xFF262A31.toInt(), dp(14).toFloat())
            addView(TextView(context).apply {
                text = label; setTextColor(Color.WHITE); textSize = 16f
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(toggle)
            bounceOnPress()
            setOnClickListener { toggle.performClick() }
        }
        toggle.onChange = { v -> GameHooks.set(key, v); onChange(v) }
        return card
    }

    private fun actionCard(label: String, onClick: () -> Unit): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(16), dp(14), dp(14), dp(14))
        background = roundBg(0xFF262A31.toInt(), dp(14).toFloat())
        addView(TextView(context).apply {
            text = label; setTextColor(Color.WHITE); textSize = 16f
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        addView(TextView(context).apply {
            text = "\u203A"; setTextColor(0xFFCC1F1F.toInt()); textSize = 22f
        })
        bounceOnPress()
        setOnClickListener { onClick() }
    }

    private fun actionButton(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; setTextColor(Color.WHITE)
        background = roundBg(0xFFCC1F1F.toInt(), dp(12).toFloat())
        bounceOnPress()
        setOnClickListener { onClick() }
    }

    private fun releaseAnim(v: View) {
        v.animate().scaleX(1f).scaleY(1f).setDuration(300).setInterpolator(OvershootInterpolator(2.5f)).start()
    }

    private fun draggable(view: View, lp: WindowManager.LayoutParams, onMoveStart: () -> Unit = {}, onTap: () -> Unit) {
        var sx = 0; var sy = 0; var tx = 0f; var ty = 0f; var moved = false
        view.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    sx = lp.x; sy = lp.y; tx = e.rawX; ty = e.rawY; moved = false
                    view.animate().scaleX(0.88f).scaleY(0.88f).setDuration(100).setInterpolator(IosEase).start()
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - tx).toInt(); val dy = (e.rawY - ty).toInt()
                    if (!moved && (abs(dx) > 10 || abs(dy) > 10)) { moved = true; onMoveStart() }
                    if (moved) { lp.x = sx + dx; lp.y = sy + dy; wm.updateViewLayout(view, lp) }
                    true
                }
                MotionEvent.ACTION_UP -> { releaseAnim(view); if (!moved) onTap(); true }
                MotionEvent.ACTION_CANCEL -> { releaseAnim(view); true }
                else -> false
            }
        }
    }

    // ---------- floating bubble ----------
    private fun addBubble() {
        bubble = ImageView(this).apply { setImageResource(R.drawable.ic_logo) }
        bubbleLp = params(Gravity.TOP or Gravity.START, dp(8), dp(120)).apply {
            width = dp(52); height = dp(52)
        }
        addOverlay(bubble, bubbleLp)
        bubble.popIn()
        draggable(bubble, bubbleLp, onMoveStart = { hideMenu() }) { toggleMenu() }
    }

    private fun hideMenu() {
        val m = menu ?: return
        menu = null
        ShaderStore.onChanged = null
        shaderList = null
        val card = (m as? ViewGroup)?.getChildAt(0)
        card?.animate()?.scaleX(0.94f)?.scaleY(0.94f)?.setDuration(200)?.setInterpolator(IosEase)?.start()
        m.animate().alpha(0f).setDuration(200).setInterpolator(IosEase)
            .withEndAction { removeOverlay(m) }.start()
    }

    // ---------- big centered menu ----------
    private fun toggleMenu() {
        if (menu != null) { hideMenu(); return }

        val dm = resources.displayMetrics
        val root = FrameLayout(this).apply {
            setBackgroundColor(0x44000000)
            setOnClickListener { hideMenu() } // tap outside the card closes it
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            background = roundBg(0xF0181B20.toInt(), dp(26).toFloat())
            isClickable = true
        }

        val pages = FrameLayout(this)
        val tabs = mutableListOf<TextView>()

        // ---- Modules page ----
        val grid = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
        }
        val cards = listOf(
            moduleCard("Zoom", "zoom") { showZoomButton(it) },
            moduleCard("Own name tag", "own_name_tag") {
                GameHooks.fire("name_tag_$it")
                showNameTagHud(it)
            },
            moduleCard("Free look", "free_look") { showFreeLookButton(it) },
            moduleCard("Item physics", "item_physics") { GameHooks.fire("item_physics_$it") },
            moduleCard("Proximity voice", "proximity_voice") { showVoiceButton(it) },
            moduleCard("Replay mod", "replay_mod") {
                if (!it && Recorder.recording) stopRecording()
                showReplayControls(it)
            },
            actionCard("Resource packs") {
                GameHooks.fire("open_resource_pack_switcher")
                Toast.makeText(this, "Resource pack switcher needs the game-side module", Toast.LENGTH_SHORT).show()
            }
        )
        cards.chunked(2).forEachIndexed { rowIdx, pair ->
            val r = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            pair.forEachIndexed { colIdx, v ->
                r.addView(v, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    .apply { setMargins(dp(5), dp(5), dp(5), dp(5)) })
                v.popIn((rowIdx * 2 + colIdx) * 45L)
            }
            if (pair.size == 1) {
                r.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
            }
            grid.addView(r)
        }
        val modulesPage = ScrollView(this).apply { addView(grid) }

        // ---- Replay page ----
        val status = TextView(this).apply {
            textSize = 16f; setTextColor(0xFFBBBBBB.toInt()); gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(16))
        }
        val recBtn = actionButton("") {}
        fun refreshReplayPage() {
            recBtn.text = if (Recorder.recording) "Stop recording" else "Start recording"
            status.text = if (Recorder.recording) "Recording your world..." else
                "Record your world. When you stop, the replay appears in the Files tab."
        }
        recBtn.setOnClickListener {
            if (Recorder.recording) stopRecording() else startRecording()
            refreshReplayPage()
        }
        refreshReplayPage()
        val replayPage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(30), dp(20), dp(30), dp(20))
            visibility = View.GONE
            addView(status)
            addView(recBtn, LinearLayout.LayoutParams(dp(240), dp(54)))
        }

        pages.addView(modulesPage, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        pages.addView(replayPage, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        val shaderPage = buildShaderPage()
        pages.addView(shaderPage, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        val pageViews = listOf<View>(modulesPage, replayPage, shaderPage)

        fun select(i: Int) {
            pageViews.forEachIndexed { idx, p -> p.visibility = if (idx == i) View.VISIBLE else View.GONE }
            tabs.forEachIndexed { idx, t ->
                t.background = roundBg(if (idx == i) 0xFFCC1F1F.toInt() else 0xFF1E2127.toInt(), dp(12).toFloat())
            }
            pageViews[i].slideFadeIn()
        }

        // ---- Sidebar ----
        val side = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(16), dp(12), dp(12))
            background = roundBg(0xFF111317.toInt(), dp(22).toFloat())
        }
        side.addView(ImageView(this).apply { setImageResource(R.drawable.ic_logo) },
            LinearLayout.LayoutParams(dp(44), dp(44)))
        side.addView(TextView(this).apply {
            text = "Spry CLIENT BE"; textSize = 14f; setTextColor(Color.WHITE)
            setPadding(0, dp(6), 0, dp(10))
        })
        listOf("Modules", "Replay", "Shader").forEachIndexed { i, name ->
            val t = TextView(this).apply {
                text = name; textSize = 16f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
                setPadding(dp(8), dp(12), dp(8), dp(12))
                bounceOnPress()
                setOnClickListener { select(i) }
            }
            tabs.add(t)
            side.addView(t, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(8) })
        }
        side.addView(View(this), LinearLayout.LayoutParams(1, 0, 1f))
        side.addView(actionButton("Close bubble") { stopSelf() },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(44)))

        select(0)

        card.addView(side, LinearLayout.LayoutParams(dp(170), LinearLayout.LayoutParams.MATCH_PARENT)
            .apply { setMargins(dp(8), dp(8), dp(4), dp(8)) })
        card.addView(pages, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))

        root.addView(card, FrameLayout.LayoutParams(
            (dm.widthPixels * 0.74f).toInt(), (dm.heightPixels * 0.84f).toInt(), Gravity.CENTER
        ))

        menu = root
        addOverlay(root, fullParams())

        // open animation
        root.alpha = 0f
        root.animate().alpha(1f).setDuration(240).setInterpolator(IosEase).start()
        card.popIn()
        card.bounceText()
    }

    // ---------- shader tab ----------
    private fun say(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

    private fun buildShaderPage(): View {
        val page = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(14), dp(14), dp(14))
            visibility = View.GONE
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(TextView(this).apply {
            text = "Shaders"; textSize = 18f; setTextColor(Color.WHITE)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        top.addView(actionButton("Import shader") {
            startActivity(Intent(this, ShaderImportActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(44)))
        page.addView(top)

        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        shaderList = list
        page.addView(
            ScrollView(this).apply { addView(list) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f).apply { topMargin = dp(8) }
        )
        page.addView(TextView(this).apply {
            text = "The switch sends the pack to Minecraft. Then turn it on in Settings > Global Resources."
            setTextColor(Color.GRAY); textSize = 12f
        })
        ShaderStore.onChanged = { ui.post { refreshShaderPage() } }
        refreshShaderPage()
        return page
    }

    private fun refreshShaderPage() {
        val list = shaderList ?: return
        list.removeAllViews()
        val enabled = ShaderStore.enabledId(this)
        val pkg = getSharedPreferences("files", MODE_PRIVATE).getString("last_pkg", "com.mojang.minecraftpe")
            ?: "com.mojang.minecraftpe"
        for (p in ShaderStore.list(this)) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14), dp(12), dp(12), dp(12))
                background = roundBg(0xFF262A31.toInt(), dp(14).toFloat())
            }
            val names = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            names.addView(TextView(this).apply {
                text = p.name + (if (p.builtIn) "  (default)" else "")
                setTextColor(Color.WHITE); textSize = 16f
            })
            names.addView(TextView(this).apply {
                text = "v" + p.version + (if (p.pbr) "  \u2022  needs Vibrant Visuals" else "") +
                        (if (p.missing) "  \u2022  file not in this build" else "")
                setTextColor(Color.GRAY); textSize = 12f
            })
            row.addView(names, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

            val toggle = PillToggle(this)
            toggle.toggleTo(enabled == p.id, false)
            toggle.onChange = { on ->
                if (!on) {
                    ShaderStore.setEnabled(this, null)
                    ShaderStore.markInstalled(this, p.id, false)
                    say("Off here. Turn it off in Settings > Global Resources too.")
                } else if (p.missing) {
                    say("The default shader file is not in this build yet.")
                    ui.post { refreshShaderPage() }
                } else {
                    ShaderStore.setEnabled(this, p.id)
                    say("Handing " + p.name + " to Minecraft...")
                    ShaderStore.handOver(this, pkg, p.id) { msg -> say(msg) }
                }
            }
            row.addView(toggle)
            if (!p.builtIn) {
                row.addView(deleteShaderButton(p),
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(40)).apply { leftMargin = dp(8) })
            }
            list.addView(row, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { bottomMargin = dp(8) })
        }
        list.bounceText()
    }

    /** Two taps: the first arms it ("Sure?"), the second deletes. */
    private fun deleteShaderButton(p: ShaderStore.Pack): View {
        val b = actionButton("Delete") {}
        var armed = false
        b.setOnClickListener {
            if (!armed) {
                armed = true
                b.text = "Sure?"
                ui.postDelayed({ armed = false; b.text = "Delete" }, 3000)
            } else {
                ShaderStore.delete(this, p.id)
            }
        }
        return b
    }

    // ---------- recorder ----------
    private fun startRecording() {
        if (Recorder.recording) return
        Recorder.start()
        GameHooks.set("replay", true)
        updateReplayControls()
        Toast.makeText(this, "Recording started", Toast.LENGTH_SHORT).show()
    }

    private fun stopRecording() {
        val wasRecording = Recorder.recording
        val r = Recorder.stop(this)
        GameHooks.set("replay", false)
        updateReplayControls()
        if (r != null) {
            Toast.makeText(this, "Replay saved. Find it in the Files tab", Toast.LENGTH_LONG).show()
        } else if (wasRecording) {
            Toast.makeText(
                this,
                "Nothing was recorded: the launcher can't see inside the game. Use the Replay Recorder module in BedrockTools, then import its file here.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun controlBtn(label: String, color: Int, onClick: () -> Unit) = TextView(this).apply {
        text = label; setTextColor(Color.WHITE); textSize = 13f; gravity = Gravity.CENTER
        setPadding(dp(14), dp(7), dp(14), dp(7))
        background = roundBg(color, dp(14).toFloat())
        bounceOnPress()
        setOnClickListener { onClick() }
    }

    /** Start and Stop buttons that float over the game while Replay mod is on. */
    private fun showReplayControls(on: Boolean) {
        ui.removeCallbacks(recTick)
        recDotAnim?.cancel(); recDotAnim = null
        removeOverlay(recHud)
        recHud = null; recText = null; recDot = null; recStartBtn = null; recStopBtn = null
        if (!on) return

        val dot = View(this).apply { background = circleBg(0xFFFF3B30.toInt()) }
        val txt = TextView(this).apply {
            text = "Replay ready"; setTextColor(Color.WHITE); textSize = 13f
            setPadding(dp(8), 0, dp(10), 0)
        }
        val start = controlBtn("Start", 0xFF2E9E3A.toInt()) { startRecording() }
        val stop = controlBtn("Stop", 0xFFCC1F1F.toInt()) { stopRecording() }
        val pill = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(6), dp(8), dp(6))
            background = roundBg(0xCC111317.toInt(), dp(20).toFloat())
            addView(dot, LinearLayout.LayoutParams(dp(10), dp(10)))
            addView(txt)
            addView(start)
            addView(stop, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                .apply { leftMargin = dp(6) })
        }
        recDot = dot; recText = txt; recStartBtn = start; recStopBtn = stop; recHud = pill
        addOverlay(pill, params(Gravity.TOP or Gravity.START, dp(72), dp(8)))
        pill.popIn()
        pill.bounceText()
        updateReplayControls()
        ui.post(recTick)
    }

    private fun updateReplayControls() {
        val rec = Recorder.recording
        recStartBtn?.alpha = if (rec) 0.35f else 1f
        recStopBtn?.alpha = if (rec) 1f else 0.35f
        val d = recDot
        if (rec && d != null) {
            d.alpha = 1f
            if (recDotAnim == null) {
                recDotAnim = ObjectAnimator.ofFloat(d, View.ALPHA, 1f, 0.25f).apply {
                    duration = 700
                    repeatMode = ValueAnimator.REVERSE
                    repeatCount = ValueAnimator.INFINITE
                    start()
                }
            }
        } else {
            recDotAnim?.cancel(); recDotAnim = null
            d?.alpha = 0.35f
        }
    }

    // ---------- name tag HUD with pixel speaking icons ----------
    private fun ownName(): String =
        getSharedPreferences("account", MODE_PRIVATE).getString("gamertag", null) ?: "You"

    private fun showNameTagHud(on: Boolean) {
        removeOverlay(nameHud); nameHud = null
        VoiceState.listener = null
        if (!on) return
        val hud = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = roundBg(0x99000000.toInt(), dp(12).toFloat())
        }
        nameHud = hud
        val lp = params(Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, dp(8))
        lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        addOverlay(hud, lp)
        hud.popIn()
        VoiceState.listener = { renderNameHud() }
        renderNameHud()
    }

    private fun renderNameHud() {
        val hud = nameHud ?: return
        hud.removeAllViews()
        val names = linkedSetOf(ownName())
        names.addAll(VoiceState.knownPlayers())
        names.forEach { n ->
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(TextView(this).apply {
                text = n; setTextColor(Color.WHITE); textSize = 15f
                setShadowLayer(3f, 0f, 1f, Color.BLACK)
            })
            if (VoiceState.isSpeaking(n)) {
                row.addView(PixelSpeakerView(this),
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                        .apply { leftMargin = dp(8) })
            }
            hud.addView(row)
        }
        hud.bounceText()
    }

    // ---------- in-game buttons ----------
    private fun showZoomButton(on: Boolean) {
        removeOverlay(zoomBtn); zoomBtn = null
        if (!on) return
        val b = circleButton("Zoom")
        b.setOnTouchListener { v, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> {
                    v.animate().scaleX(0.9f).scaleY(0.9f).setDuration(100).start()
                    GameHooks.set("zoom_holding", true); true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    releaseAnim(v)
                    GameHooks.set("zoom_holding", false); true
                }
                else -> false
            }
        }
        zoomBtn = b
        addOverlay(b, params(Gravity.TOP or Gravity.END, dp(24), dp(100)))
        b.popIn()
    }

    private fun showFreeLookButton(on: Boolean) {
        removeOverlay(freeLookBtn); freeLookBtn = null
        if (!on) return
        val b = circleButton("Look")
        b.bounceOnPress()
        b.setOnClickListener {
            GameHooks.set("free_look_active", !GameHooks.get("free_look_active"))
        }
        freeLookBtn = b
        addOverlay(b, params(Gravity.TOP or Gravity.END, dp(24), dp(170)))
        b.popIn()
    }

    private fun showVoiceButton(on: Boolean) {
        removeOverlay(voiceBtn); voiceBtn = null
        removeOverlay(voicePanel); voicePanel = null
        if (!on) {
            VoiceNet.stop()
            GameHooks.set("voice_chat", false)
            return
        }
        val b = PixelMicView(this)
        b.active = GameHooks.get("voice_chat")
        b.bounceOnPress()
        b.setOnClickListener {
            if (voicePanel != null) closeVoicePanel() else showVoicePanel()
        }
        voiceBtn = b
        addOverlay(b, params(Gravity.BOTTOM or Gravity.START, dp(16), dp(16)))
        b.popIn()
    }

    private fun micGranted() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    private fun voicePrefs() = getSharedPreferences("voice", MODE_PRIVATE)

    /** Turns the microphone + network voice chat on or off. */
    private fun setVoice(on: Boolean) {
        if (!on) {
            VoiceNet.stop()
            (voiceBtn as? PixelMicView)?.active = false
            return
        }
        if (!micGranted()) {
            // ask for the microphone; the user turns voice chat on again afterwards
            startActivity(Intent(this, PermissionActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            voiceFailed("Allow the microphone, then turn voice chat on again")
            return
        }
        val server = voicePrefs().getString("server", "") ?: ""
        if (server.isBlank()) {
            voiceFailed("Set the voice server first (Home tab, Add Minecraft account)")
            return
        }
        val group = voicePrefs().getString("group", "main") ?: "main"
        VoiceNet.start(applicationContext, server, ownName(), group) { msg ->
            ui.post { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() }
        }
        (voiceBtn as? PixelMicView)?.active = true
    }

    private fun voiceFailed(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
        GameHooks.set("voice_chat", false)
        (voiceBtn as? PixelMicView)?.active = false
        ui.post { showVoicePanel() }
    }

    private fun restartVoice() {
        if (VoiceNet.running) {
            VoiceNet.stop()
            ui.postDelayed({ setVoice(true) }, 400)
        }
    }

    private fun closeVoicePanel() {
        val m = voicePanel ?: return
        voicePanel = null
        m.animate().alpha(0f).setDuration(200).setInterpolator(IosEase)
            .withEndAction { removeOverlay(m) }.start()
    }

    private fun showVoicePanel() {
        val wasOpen = voicePanel != null
        removeOverlay(voicePanel)
        voicePanel = null
        val p = panel()
        val gap = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { bottomMargin = dp(6) }

        p.addView(moduleCard("Turn on voice chat", "voice_chat") { setVoice(it) }, gap)
        p.addView(moduleCard("Call mode (hear everyone)", "voice_call") { VoiceNet.callMode = it }, gap)
        p.addView(moduleCard("Mute microphone", "voice_mute") {
            VoiceNet.muted = it
            (voiceBtn as? PixelMicView)?.active = VoiceNet.running && !it
        }, gap)
        p.addView(moduleCard("Use earpiece / headset", "voice_earpiece") { VoiceNet.switchSpeaker(!it) }, gap)

        p.addView(TextView(this).apply {
            text = "Players you can hear (within " + VoiceNet.RADIUS.toInt() + " blocks):"
            setTextColor(Color.LTGRAY)
        })
        val heard = VoiceState.knownPlayers().filter { it != ownName() }
        if (heard.isEmpty()) {
            p.addView(TextView(this).apply { text = "\u2022 nobody yet"; setTextColor(Color.GRAY) })
        } else {
            heard.forEach { n ->
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                row.addView(TextView(this).apply { text = "\u2022 $n"; setTextColor(Color.WHITE) })
                if (VoiceState.isSpeaking(n)) {
                    row.addView(PixelSpeakerView(this),
                        LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                            .apply { leftMargin = dp(8) })
                }
                p.addView(row)
            }
        }

        p.addView(actionButton("Test speaking icon") {
            if (!GameHooks.get("own_name_tag")) {
                Toast.makeText(this, "Turn on Own name tag to see the icon", Toast.LENGTH_SHORT).show()
            }
            VoiceState.setSpeaking(ownName(), true)
            ui.postDelayed({ VoiceState.setSpeaking(ownName(), false) }, 2500)
        }, gap)

        val group = voicePrefs().getString("group", "main") ?: "main"
        p.addView(TextView(this).apply {
            text = "Voice group: $group"; setTextColor(Color.LTGRAY)
            setPadding(0, dp(8), 0, dp(4))
        })
        if (!inGroup) {
            p.addView(actionButton("Create group") {
                val code = "g" + (1000..9999).random()
                voicePrefs().edit().putString("group", code).apply()
                inGroup = true
                GameHooks.fire("voice_group_create")
                Toast.makeText(this, "Group $code. Friends type it as Voice group in Add Minecraft account", Toast.LENGTH_LONG).show()
                restartVoice()
                showVoicePanel()
            }, gap)
        } else {
            p.addView(actionButton("Leave group") {
                voicePrefs().edit().putString("group", "main").apply()
                inGroup = false
                GameHooks.fire("voice_group_leave")
                restartVoice()
                showVoicePanel()
            }, gap)
        }

        val dm = resources.displayMetrics
        p.isClickable = true // taps on the card must not close it
        val root = FrameLayout(this).apply {
            setBackgroundColor(0x44000000)
            setOnClickListener { closeVoicePanel() } // tap outside to close
        }
        root.addView(
            ScrollView(this).apply { addView(p) },
            FrameLayout.LayoutParams((dm.widthPixels * 0.55f).toInt(), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
        )
        voicePanel = root
        addOverlay(root, fullParams())
        if (!wasOpen) {
            root.alpha = 0f
            root.animate().alpha(1f).setDuration(240).setInterpolator(IosEase).start()
            p.popIn()
        }
        p.bounceText()
    }
}
