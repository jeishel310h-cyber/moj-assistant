package com.moj.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import android.graphics.SweepGradient
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.min
import kotlin.math.sin

/** A floating glass bubble, half full of moving water. */
class WaterView(context: Context) : View(context) {
    var active = false

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val clip = Path()
    private val wave = Path()
    private var energy = 0.4f

    private fun c(value: String) = Color.parseColor(value)

    override fun onDraw(canvas: Canvas) {
        val t = SystemClock.uptimeMillis() / 1000f
        energy += ((if (active) 1f else 0.45f) - energy) * 0.05f
        val r = min(width / 2f * 0.8f, height / 2f * 0.74f)
        if (r <= 0) return
        val cx = width / 2f
        val cy = height / 2f - r * 0.1f + sin(t * 1.5f) * r * 0.07f

        // ripples under the bubble
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = r * 0.012f
        val floor = height / 2f - r * 0.1f + r * 1.22f
        for (i in 0..2) {
            val p = (t * 0.35f + i / 3f) % 1f
            paint.color = Color.argb(((1f - p) * 150).toInt(), 70, 160, 255)
            val rx = r * (0.35f + p * 0.85f)
            canvas.drawOval(cx - rx, floor - rx * 0.13f, cx + rx, floor + rx * 0.13f, paint)
        }

        paint.style = Paint.Style.FILL
        paint.shader = RadialGradient(
            cx, cy, r * 1.35f, intArrayOf(c("#803C8CFF"), c("#803C8CFF"), c("#003C8CFF")),
            floatArrayOf(0f, 0.7f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r * 1.35f, paint)
        paint.shader = RadialGradient(
            cx, cy, r, intArrayOf(c("#FF0B1650"), c("#FF12246E"), c("#FF2F7BEF")),
            floatArrayOf(0f, 0.65f, 1f), Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, r, paint)

        clip.reset()
        clip.addCircle(cx, cy, r, Path.Direction.CW)
        canvas.save()
        canvas.clipPath(clip)
        water(canvas, cx, cy, r, t * 1.9f, 0.02f, "#CC19D8FF", "#B37C5CFF")
        water(canvas, cx, cy, r, -t * 1.4f + 2f, 0.17f, "#CC1E8CFF", "#CCE45CFF")
        water(canvas, cx, cy, r, t * 2.6f + 4f, 0.36f, "#E62550E8", "#E68A3CF0")
        canvas.restore()
        paint.shader = null

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = r * 0.035f
        paint.shader = SweepGradient(
            cx, cy, intArrayOf(c("#7FE9FF"), c("#E06BFF"), c("#7FB4FF"), c("#FFFFFF"), c("#7FE9FF")), null
        )
        canvas.drawCircle(cx, cy, r, paint)
        paint.shader = null

        // glass shine
        paint.style = Paint.Style.FILL
        paint.color = c("#D9FFFFFF")
        canvas.save()
        canvas.rotate(-42f, cx - r * 0.5f, cy - r * 0.58f)
        canvas.drawOval(cx - r * 0.72f, cy - r * 0.68f, cx - r * 0.28f, cy - r * 0.48f, paint)
        canvas.restore()
        canvas.drawCircle(cx - r * 0.75f, cy - r * 0.26f, r * 0.055f, paint)
        paint.color = c("#73FFFFFF")
        canvas.drawCircle(cx + r * 0.66f, cy - r * 0.5f, r * 0.04f, paint)
        for (i in 0..4) {
            val x = cx + r * floatArrayOf(-1.2f, 1.18f, -1.05f, 1.1f, 0.6f)[i]
            val y = cy + r * floatArrayOf(-0.55f, -0.2f, 0.65f, 0.7f, -1.15f)[i] + sin(t * 1.2f + i) * r * 0.08f
            canvas.drawCircle(x, y, r * (0.018f + 0.007f * i), paint)
        }

        // voice bars
        paint.color = Color.WHITE
        val heights = floatArrayOf(0.2f, 0.34f, 0.56f, 0.34f, 0.22f)
        val bar = r * 0.085f
        for (i in heights.indices) {
            val move = 1f - energy * 0.45f * (0.5f + 0.5f * sin(t * 8f + i * 1.3f))
            val h = r * heights[i] * move
            val x = cx + (i - 2) * r * 0.16f
            val y = cy - r * 0.2f
            canvas.drawRoundRect(x - bar / 2, y - h / 2, x + bar / 2, y + h / 2, bar, bar, paint)
        }
        postInvalidateOnAnimation()
    }

    private fun water(canvas: Canvas, cx: Float, cy: Float, r: Float, phase: Float, level: Float, from: String, to: String) {
        val amplitude = r * (0.07f + 0.07f * energy)
        wave.reset()
        wave.moveTo(cx - r, cy + r)
        for (i in 0..40) {
            val x = cx - r + 2f * r * i / 40f
            wave.lineTo(x, cy + r * level + sin(i / 40f * 2.3f * PI.toFloat() + phase) * amplitude)
        }
        wave.lineTo(cx + r, cy + r)
        wave.close()
        paint.shader = LinearGradient(cx - r, cy, cx + r, cy + r, c(from), c(to), Shader.TileMode.CLAMP)
        canvas.drawPath(wave, paint)
    }
}
