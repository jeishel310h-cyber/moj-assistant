package com.moj.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

/** Soft floating blob filled with moving water and voice bars. */
class WaterView(context: Context) : View(context) {
    var active = false

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val blob = Path()
    private val wave = Path()
    private var level = 0.8f

    override fun onDraw(canvas: Canvas) {
        val t = SystemClock.uptimeMillis() / 1000f
        val size = min(width, height) * 0.78f
        val cx = width / 2f
        val cy = height / 2f + sin(t * 1.05f) * size * 0.04f

        blob.reset()
        val points = 72
        for (i in 0..points) {
            val a = (i % points) * 2f * PI.toFloat() / points
            val c = cos(a)
            val s = sin(a)
            // a squircle that slowly changes shape, so it is not a plain circle
            val square = 1f + 0.07f * (1f - cos(4f * a)) / 2f
            val wobble = 1f + 0.035f * sin(2f * a + t * 1.4f) + 0.025f * sin(3f * a - t)
            val r = size / 2f * square * wobble * 0.95f
            if (i == 0) blob.moveTo(cx + c * r, cy + s * r) else blob.lineTo(cx + c * r, cy + s * r)
        }
        blob.close()

        paint.style = Paint.Style.FILL
        paint.color = Color.parseColor("#D90B1338")
        paint.setShadowLayer(size * 0.14f, 0f, 0f, if (active) Color.parseColor("#50BEFF") else Color.parseColor("#394268"))
        canvas.drawPath(blob, paint)
        paint.clearShadowLayer()

        val target = if (active) 0.45f else 0.78f
        level += (target - level) * 0.06f
        canvas.save()
        canvas.clipPath(blob)
        water(canvas, cx, cy, size, t * 2.2f, "#8025D6FF", 0f)
        water(canvas, cx, cy, size, -t * 1.6f, "#999B5CFF", 0.04f)
        water(canvas, cx, cy, size, t * 3f, "#802A63FF", 0.08f)
        canvas.restore()

        paint.color = Color.WHITE
        val heights = floatArrayOf(0.07f, 0.13f, 0.19f, 0.23f, 0.18f, 0.12f, 0.06f)
        val bar = size * 0.028f
        val gap = size * 0.056f
        for (i in heights.indices) {
            val move = if (active) 0.6f + 0.4f * sin(t * 7f + i * 0.9f) else 0.15f
            val h = size * heights[i] * move
            val x = cx + (i - 3) * gap
            canvas.drawRoundRect(x - bar / 2, cy - h / 2 - bar / 2, x + bar / 2, cy + h / 2 + bar / 2, bar, bar, paint)
        }
        postInvalidateOnAnimation()
    }

    private fun water(canvas: Canvas, cx: Float, cy: Float, size: Float, phase: Float, color: String, offset: Float) {
        val left = cx - size * 0.65f
        val top = cy - size / 2f + size * (level + offset)
        wave.reset()
        wave.moveTo(left, cy + size)
        for (i in 0..40) {
            val x = left + size * 1.3f * i / 40f
            wave.lineTo(x, top + sin(i / 40f * 3f * PI.toFloat() + phase) * size * 0.045f)
        }
        wave.lineTo(left + size * 1.3f, cy + size)
        wave.close()
        paint.color = Color.parseColor(color)
        canvas.drawPath(wave, paint)
    }
}
