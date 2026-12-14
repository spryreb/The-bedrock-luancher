package com.example.bedrocklauncher

import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.*
import kotlin.math.abs

class BubbleService : Service() {
    private lateinit var wm: WindowManager
    private val added = mutableListOf<View>()

    private lateinit var bubble: ImageView
    private lateinit var bubbleLp: WindowManager.LayoutParams
    private var menu: View? = null
    private var zoomBtn: View? = null
    private var freeLookBtn: View? = null
    private var voiceBtn: View? = null
    private var voicePanel: View? = null
    private var inGroup = false
    private var nameHud: LinearLayout? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        addBubble()
        GameHooks.fire("fps_boost_requested")
    }

    override fun onDestroy() {
        if (Recorder.recording) Recorder.stop(this)
        VoiceState.listener = null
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
        setPadding(dp(14), dp(10), dp(14), dp(10))
        background = roundBg(0xEE1C1F24.toInt(), dp(14).toFloat())
    }

    private fun toggleRow(label: String, key: String, big: Boolean = false, onChange: (Boolean) -> Unit) =
        Switch(this).apply {
            text = label; setTextColor(Color.WHITE)
            if (big) textSize = 18f
            isChecked = GameHooks.get(key)
            setPadding(0, dp(if (big) 12 else 6), 0, dp(if (big) 12 else 6))
            setOnCheckedChangeListener { _, checked ->
                GameHooks.set(key, checked); onChange(checked)
            }
        }

    private fun actionButton(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label; isAllCaps = false; setTextColor(Color.WHITE)
        background = roundBg(0xFFCC1F1F.toInt(), dp(8).toFloat())
        setOnClickListener { onClick() }
    }

    private fun draggable(view: View, lp: WindowManager.LayoutParams, onMoveStart: () -> Unit = {}, onTap: () -> Unit) {
        var sx = 0; var sy = 0; var tx = 0f; var ty = 0f; var moved = false
        view.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { sx = lp.x; sy = lp.y; tx = e.rawX; ty = e.rawY; moved = false; true }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (e.rawX - tx).toInt(); val dy = (e.rawY - ty).toInt()
                    if (!moved && (abs(dx) > 10 || abs(dy) > 10)) { moved = true; onMoveStart() }
                    if (moved) { lp.x = sx + dx; lp.y = sy + dy; wm.updateViewLayout(view, lp) }
                    true
                }
                MotionEvent.ACTION_UP -> { if (!moved) onTap(); true }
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
        draggable(bubble, bubbleLp, onMoveStart = { hideMenu() }) { toggleMenu() }
    }

    private fun hideMenu() { removeOverlay(menu); menu = null }

    // ---------- big centered menu ----------
    private fun toggleMenu() {
        if (menu != null) { hideMenu(); return }

        val dm = resources.displayMetrics
        val root = FrameLayout(this).apply {
            setBackgroundColor(0x44000000)
            setOnClickListener { hideMenu() } // tap outside the card closes it
        }

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(18), dp(24), dp(18))
            background = roundBg(0xF21C1F24.toInt(), dp(20).toFloat())
            isClickable = true
        }
        card.addView(TextView(this).apply {
            text = "Spry CLIENT BE"; textSize = 22f; setTextColor(Color.WHITE)
            setPadding(0, 0, 0, dp(8))
        })

        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        list.addView(toggleRow("Turn on zoom", "zoom", true) { showZoomButton(it) })
        list.addView(toggleRow("Show own name tag", "own_name_tag", true) {
            GameHooks.fire("name_tag_$it")
            showNameTagHud(it)
        })
        list.addView(toggleRow("Free look", "free_look", true) { showFreeLookButton(it) })
        list.addView(toggleRow("Item physics", "item_physics", true) { GameHooks.fire("item_physics_$it") })
        list.addView(toggleRow("Allow proximity voice chat", "proximity_voice", true) { showVoiceButton(it) })
        list.addView(toggleRow("Replay mod (record)", "replay", true) { on ->
            if (on) {
                Recorder.start()
                Toast.makeText(this, "Recording started", Toast.LENGTH_SHORT).show()
            } else {
                val r = Recorder.stop(this)
                if (r != null) Toast.makeText(this, "Replay saved. Find it in the Files tab", Toast.LENGTH_LONG).show()
            }
        })
        list.addView(actionButton("Switch resource pack") {
            GameHooks.fire("open_resource_pack_switcher")
            Toast.makeText(this, "Resource pack switcher needs the game-side module", Toast.LENGTH_SHORT).show()
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48)).apply { topMargin = dp(10) })

        val scroll = ScrollView(this).apply { addView(list) }
        card.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        val bottom = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        bottom.addView(actionButton("Close menu") { hideMenu() },
            LinearLayout.LayoutParams(0, dp(46), 1f).apply { rightMargin = dp(6) })
        bottom.addView(actionButton("Close bubble") { stopSelf() },
            LinearLayout.LayoutParams(0, dp(46), 1f).apply { leftMargin = dp(6) })
        card.addView(bottom, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10)
        })

        root.addView(card, FrameLayout.LayoutParams(
            (dm.widthPixels * 0.62f).toInt(), (dm.heightPixels * 0.82f).toInt(), Gravity.CENTER
        ))

        menu = root
        addOverlay(root, fullParams())
    }

    // ---------- name tag HUD with speaking icons ----------
    private fun ownName(): String =
        getSharedPreferences("account", MODE_PRIVATE).getString("gamertag", null) ?: "You"

    private fun showNameTagHud(on: Boolean) {
        removeOverlay(nameHud); nameHud = null
        VoiceState.listener = null
        if (!on) return
        val hud = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(8), dp(14), dp(8))
            background = roundBg(0x99000000.toInt(), dp(10).toFloat())
        }
        nameHud = hud
        val lp = params(Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, dp(8))
        lp.flags = lp.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
        addOverlay(hud, lp)
        VoiceState.listener = { renderNameHud() }
        renderNameHud()
    }

    private fun renderNameHud() {
        val hud = nameHud ?: return
        hud.removeAllViews()
        val names = linkedSetOf(ownName())
        names.addAll(VoiceState.knownPlayers())
        names.forEach { n ->
            hud.addView(TextView(this).apply {
                text = if (VoiceState.isSpeaking(n)) "$n  \uD83D\uDD0A" else n
                setTextColor(Color.WHITE); textSize = 15f
            })
        }
    }

    // ---------- in-game buttons ----------
    private fun showZoomButton(on: Boolean) {
        removeOverlay(zoomBtn); zoomBtn = null
        if (!on) return
        val b = circleButton("Zoom")
        b.setOnTouchListener { _, e ->
            when (e.action) {
                MotionEvent.ACTION_DOWN -> { GameHooks.set("zoom_holding", true); true }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { GameHooks.set("zoom_holding", false); true }
                else -> false
            }
        }
        zoomBtn = b
        addOverlay(b, params(Gravity.TOP or Gravity.END, dp(24), dp(100)))
    }

    private fun showFreeLookButton(on: Boolean) {
        removeOverlay(freeLookBtn); freeLookBtn = null
        if (!on) return
        val b = circleButton("Look")
        b.setOnClickListener {
            GameHooks.set("free_look_active", !GameHooks.get("free_look_active"))
        }
        freeLookBtn = b
        addOverlay(b, params(Gravity.TOP or Gravity.END, dp(24), dp(170)))
    }

    private fun showVoiceButton(on: Boolean) {
        removeOverlay(voiceBtn); voiceBtn = null
        removeOverlay(voicePanel); voicePanel = null
        if (!on) return
        val b = PixelMicView(this)
        b.active = GameHooks.get("voice_chat")
        b.setOnClickListener { if (voicePanel != null) { removeOverlay(voicePanel); voicePanel = null } else showVoicePanel() }
        voiceBtn = b
        addOverlay(b, params(Gravity.BOTTOM or Gravity.START, dp(16), dp(16)))
    }

    private fun showVoicePanel() {
        removeOverlay(voicePanel)
        val p = panel()
        p.addView(toggleRow("Turn on voice chat", "voice_chat") {
            GameHooks.fire("voice_$it")
            (voiceBtn as? PixelMicView)?.active = it
        })
        p.addView(actionButton("Test speaking icon") {
            if (!GameHooks.get("own_name_tag")) {
                Toast.makeText(this, "Turn on Show own name tag to see the icon", Toast.LENGTH_SHORT).show()
            }
            VoiceState.setSpeaking(ownName(), true)
            Handler(Looper.getMainLooper()).postDelayed({ VoiceState.setSpeaking(ownName(), false) }, 2500)
        })
        if (!inGroup) {
            p.addView(actionButton("Create group") { inGroup = true; GameHooks.fire("voice_group_create"); showVoicePanel() })
        } else {
            p.addView(TextView(this).apply {
                text = "Players in group (launcher users with voice chat on):"
                setTextColor(Color.LTGRAY)
            })
            listOf("You").forEach { name ->
                p.addView(TextView(this).apply { text = "• $name"; setTextColor(Color.WHITE) })
            }
            p.addView(actionButton("Leave group") { inGroup = false; GameHooks.fire("voice_group_leave"); showVoicePanel() })
        }
        voicePanel = p
        addOverlay(p, params(Gravity.BOTTOM or Gravity.START, dp(16), dp(80)))
    }
}
