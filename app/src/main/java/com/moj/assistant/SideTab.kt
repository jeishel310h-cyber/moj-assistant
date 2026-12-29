package com.moj.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.sin

/** The small pill on the side of the phone: a water bubble and voice bars. */
class SideTab(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clip = Path()

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        val t = SystemClock.uptimeMillis() / 1000f
        val w = width.toFloat()
        val full = height.toFloat()
        // leave room around the pill for its glow
        val h = full - 20 * d
        val right = w - 12 * d
        val r = h / 2
        canvas.save()
        canvas.translate(0f, 10 * d)

        val pulse = 0.5f + 0.5f * sin(t * 2.5f)
        val rim = LinearGradient(
            0f, 0f, right, h,
            intArrayOf(Color.parseColor("#3EF0FF"), Color.parseColor("#8A6CFF"), Color.parseColor("#FF4FD8")),
            null, Shader.TileMode.CLAMP
        )
        paint.style = Paint.Style.FILL
        paint.color = Color.parseColor("#141F66")
        paint.setShadowLayer((7 + 4 * pulse) * d, 0f, 0f, Color.parseColor("#E03EC8FF"))
        canvas.drawRoundRect(-r, d, right - d, h - d, r, r, paint)
        paint.clearShadowLayer()
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2.5f * d
        paint.color = Color.WHITE
        paint.shader = rim
        canvas.drawRoundRect(-r, d, right - d, h - d, r, r, paint)
        paint.shader = null
        paint.style = Paint.Style.FILL
        paint.color = Color.parseColor("#30FFFFFF")
        canvas.drawRoundRect(-r, 4 * d, right - 8 * d, h * 0.42f, r / 2, r / 2, paint)

        val cx = 26 * d
        val cy = h / 2 + sin(t * 2f) * 1.5f * d
        val o = 16 * d
        clip.reset()
        clip.addCircle(cx, cy, o, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clip)
        canvas.drawColor(Color.parseColor("#12246E"))
        paint.shader = LinearGradient(
            cx - o, cy, cx + o, cy + o, Color.parseColor("#19D8FF"), Color.parseColor("#E45CFF"), Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx + sin(t * 2.4f) * 6 * d, cy + 19 * d, 21 * d, paint)
        paint.shader = null
        canvas.restore()
        paint.color = Color.parseColor("#D9FFFFFF")
        canvas.drawCircle(cx - 6 * d, cy - 7 * d, 3 * d, paint)

        paint.color = Color.WHITE
        val heights = floatArrayOf(8f, 15f, 11f, 7f)
        for (i in heights.indices) {
            val bar = heights[i] * d * (0.6f + 0.4f * sin(t * 6f + i))
            val x = 53 * d + i * 6 * d
            canvas.drawRoundRect(x - 1.5f * d, h / 2 - bar / 2, x + 1.5f * d, h / 2 + bar / 2, 2 * d, 2 * d, paint)
        }
        canvas.restore()
        postInvalidateDelayed(40)
    }
}
