package com.example.bedrocklauncher

import android.app.Service
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Build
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

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        addBubble()
        GameHooks.fire("fps_boost_requested") // hook for your game-side performance module
    }

    override fun onDestroy() {
        added.toList().forEach { removeOverlay(it) }
        super.onDestroy()
    }

    // ---------- helpers ----------
    @Suppress("DEPRECATION")
    private fun params(gravity: Int, x: Int, y: Int) = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        if (Build.VERSION.SDK_INT >= 26) WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        else WindowManager.LayoutParams.TYPE_PHONE,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
        PixelFormat.TRANSLUCENT
    ).apply { this.gravity = gravity; this.x = x; this.y = y }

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
        layoutParams = ViewGroupParams(dp(56), dp(56))
    }

    private fun ViewGroupParams(w: Int, h: Int) = FrameLayout.LayoutParams(w, h)

    private fun panel(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(10), dp(14), dp(10))
        background = roundBg(0xEE1C1F24.toInt(), dp(14).toFloat())
    }

    private fun toggleRow(label: String, key: String, onChange: (Boolean) -> Unit) = Switch(this).apply {
        text = label; setTextColor(Color.WHITE)
        isChecked = GameHooks.get(key)
        setPadding(0, dp(6), 0, dp(6))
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

    private fun toggleMenu() {
        if (menu != null) { hideMenu(); return }

        val p = panel()
        p.addView(toggleRow("Turn on zoom", "zoom") { showZoomButton(it) })
        p.addView(toggleRow("Show own name tag", "own_name_tag") { GameHooks.fire("name_tag_$it") })
        p.addView(toggleRow("Free look", "free_look") { showFreeLookButton(it) })
        p.addView(toggleRow("Item physics", "item_physics") { GameHooks.fire("item_physics_$it") })
        p.addView(toggleRow("Allow proximity voice chat", "proximity_voice") { showVoiceButton(it) })
        p.addView(actionButton("Switch resource pack") {
            GameHooks.fire("open_resource_pack_switcher")
            Toast.makeText(this, "Resource pack switcher needs the game-side module", Toast.LENGTH_SHORT).show()
        })
        p.addView(actionButton("Close bubble") { stopSelf() })

        menu = p
        addOverlay(p, params(Gravity.TOP or Gravity.START, bubbleLp.x + dp(60), bubbleLp.y))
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
        val b = circleButton("Voice")
        b.setOnClickListener { if (voicePanel != null) { removeOverlay(voicePanel); voicePanel = null } else showVoicePanel() }
        voiceBtn = b
        addOverlay(b, params(Gravity.BOTTOM or Gravity.START, dp(16), dp(16)))
    }

    private fun showVoicePanel() {
        removeOverlay(voicePanel)
        val p = panel()
        p.addView(toggleRow("Turn on voice chat", "voice_chat") { GameHooks.fire("voice_$it") })
        if (!inGroup) {
            p.addView(actionButton("Create group") { inGroup = true; GameHooks.fire("voice_group_create"); showVoicePanel() })
        } else {
            p.addView(TextView(this).apply {
                text = "Players in group (launcher users with voice chat on):"
                setTextColor(Color.LTGRAY)
            })
            // Placeholder list. A real list needs a voice/relay server that reports nearby players.
            listOf("You").forEach { name ->
                p.addView(TextView(this).apply { text = "• $name"; setTextColor(Color.WHITE) })
            }
            p.addView(actionButton("Leave group") { inGroup = false; GameHooks.fire("voice_group_leave"); showVoicePanel() })
        }
        voicePanel = p
        addOverlay(p, params(Gravity.BOTTOM or Gravity.START, dp(16), dp(80)))
    }
}
