package com.example.bedrocklauncher

import android.animation.ArgbEvaluator
import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.animation.OvershootInterpolator
import android.view.animation.PathInterpolator
import android.widget.EditText
import android.widget.TextView

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

fun roundBg(color: Int, radiusPx: Float): GradientDrawable =
    GradientDrawable().apply { setColor(color); cornerRadius = radiusPx }

fun circleBg(color: Int): GradientDrawable =
    GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }

// ---------------------------------------------------------------- animations

/** Smooth "iOS-like" ease: quick start, long soft landing. */
val IosEase = PathInterpolator(0.22f, 1f, 0.36f, 1f)

/** Shrinks slightly while pressed and springs back when released. */
fun View.bounceOnPress() {
    setOnTouchListener { v, e ->
        when (e.action) {
            MotionEvent.ACTION_DOWN ->
                v.animate().scaleX(0.94f).scaleY(0.94f).setDuration(110).setInterpolator(IosEase).start()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                v.animate().scaleX(1f).scaleY(1f).setDuration(320).setInterpolator(OvershootInterpolator(2.2f)).start()
        }
        false
    }
}

/** Fades, scales and slides a view in (menus, cards, buttons appearing). */
fun View.popIn(delay: Long = 0) {
    alpha = 0f
    scaleX = 0.9f
    scaleY = 0.9f
    translationY = context.dp(14).toFloat()
    animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
        .setStartDelay(delay).setDuration(380).setInterpolator(IosEase).start()
}

/** Used when switching tabs/pages. */
fun View.slideFadeIn() {
    alpha = 0f
    translationX = context.dp(24).toFloat()
    animate().alpha(1f).translationX(0f).setDuration(380).setInterpolator(IosEase).start()
}

/** Makes every text inside this view float up and down, each one slightly out of step. */
fun View.bounceText() {
    if (this is ViewGroup) {
        for (i in 0 until childCount) getChildAt(i).bounceText()
        return
    }
    if (this !is TextView || this is EditText) return
    val a = ObjectAnimator.ofFloat(this, View.TRANSLATION_Y, 0f, -context.dp(3).toFloat())
    a.duration = 650
    a.repeatMode = ValueAnimator.REVERSE
    a.repeatCount = ValueAnimator.INFINITE
    a.interpolator = AccelerateDecelerateInterpolator()
    a.startDelay = (Math.abs(hashCode()) % 500).toLong()
    a.start()
    addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) {}
        override fun onViewDetachedFromWindow(v: View) { a.cancel() }
    })
}

// ---------------------------------------------------------------- pixel icons

object PixelIcons {
    const val SPEAKER_W = 11
    const val SPEAKER_H = 9

    val SPEAKER = listOf(
        "....#......",
        "...##...#..",
        "..###....#.",
        "####..#..#.",
        "####..#..#.",
        "####..#..#.",
        "..###....#.",
        "...##...#..",
        "....#......"
    )

    private val paint = Paint().apply { isAntiAlias = false }

    fun drawSpeaker(c: Canvas, x: Float, y: Float, px: Float, color: Int) {
        paint.color = color
        SPEAKER.forEachIndexed { r, line ->
            line.forEachIndexed { col, ch ->
                if (ch == '#') {
                    c.drawRect(x + col * px, y + r * px, x + (col + 1) * px, y + (r + 1) * px, paint)
                }
            }
        }
    }
}

/** Pixel-art volume icon, shown beside the names of players who are talking. */
class PixelSpeakerView(ctx: Context) : View(ctx) {
    private val px = ctx.dp(2).toFloat()

    override fun onMeasure(w: Int, h: Int) {
        setMeasuredDimension((PixelIcons.SPEAKER_W * px).toInt(), (PixelIcons.SPEAKER_H * px).toInt())
    }

    override fun onDraw(c: Canvas) {
        PixelIcons.drawSpeaker(c, 0f, 0f, px, 0xFF4CD964.toInt())
    }
}

/** Minecraft-style pixel microphone. Red when voice chat is off, green when on. */
class PixelMicView(context: Context) : View(context) {
    private val rows = listOf(
        "...###...",
        "..#####..",
        "..#####..",
        "..#####..",
        "#.#####.#",
        "#.#####.#",
        "##.###.##",
        ".##...##.",
        "..#####..",
        "....#....",
        "....#....",
        "..#####.."
    )
    private val paint = Paint().apply { isAntiAlias = false }

    var active = false
        set(value) { field = value; invalidate() }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(context.dp(56), context.dp(56))
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val border = w / 14f

        paint.color = 0xFF2B2B2B.toInt()
        canvas.drawRect(0f, 0f, w, h, paint)
        paint.color = if (active) 0xFF2E9E3A.toInt() else 0xFFCC1F1F.toInt()
        canvas.drawRect(border, border, w - border, h - border, paint)

        val cols = rows[0].length
        val px = minOf((w - 4 * border) / cols, (h - 4 * border) / rows.size)
        val left = (w - px * cols) / 2f
        val top = (h - px * rows.size) / 2f

        paint.color = 0xFFFFFFFF.toInt()
        rows.forEachIndexed { r, line ->
            line.forEachIndexed { c, ch ->
                if (ch == '#') {
                    canvas.drawRect(
                        left + c * px, top + r * px,
                        left + (c + 1) * px, top + (r + 1) * px, paint
                    )
                }
            }
        }
    }
}

/** Rounded on/off switch whose knob glides across. */
class PillToggle(ctx: Context) : View(ctx) {
    var on = false
        private set
    var onChange: ((Boolean) -> Unit)? = null

    private var t = 0f
    private val trackPaint = Paint().apply { isAntiAlias = true }
    private val knobPaint = Paint().apply { isAntiAlias = true; color = 0xFFFFFFFF.toInt() }
    private val argb = ArgbEvaluator()

    init {
        setOnClickListener {
            toggleTo(!on)
            onChange?.invoke(on)
        }
    }

    override fun onMeasure(w: Int, h: Int) {
        setMeasuredDimension(context.dp(46), context.dp(26))
    }

    fun toggleTo(value: Boolean, animate: Boolean = true) {
        on = value
        val target = if (value) 1f else 0f
        if (!animate) { t = target; invalidate(); return }
        ValueAnimator.ofFloat(t, target).apply {
            duration = 280
            interpolator = IosEase
            addUpdateListener { t = it.animatedValue as Float; invalidate() }
            start()
        }
    }

    override fun onDraw(c: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        trackPaint.color = argb.evaluate(t, 0xFF3A3F47.toInt(), 0xFFCC1F1F.toInt()) as Int
        c.drawRoundRect(0f, 0f, w, h, h / 2f, h / 2f, trackPaint)
        val pad = h * 0.12f
        val r = h / 2f - pad
        val cx = pad + r + (w - 2f * pad - 2f * r) * t
        c.drawCircle(cx, h / 2f, r, knobPaint)
    }
}
