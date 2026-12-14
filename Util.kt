package com.example.bedrocklauncher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.drawable.GradientDrawable
import android.view.View

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

fun roundBg(color: Int, radiusPx: Float): GradientDrawable =
    GradientDrawable().apply { setColor(color); cornerRadius = radiusPx }

fun circleBg(color: Int): GradientDrawable =
    GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) }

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
