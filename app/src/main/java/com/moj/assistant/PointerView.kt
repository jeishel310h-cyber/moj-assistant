package com.moj.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.os.SystemClock
import android.view.View
import kotlin.math.atan2
import kotlin.math.min

/** Neon frame, a caption, and a paper airplane that flies to the thing being pressed and waits there. */
class PointerView(context: Context) : View(context) {
    var caption = ""
    var targetX = -1f
    var targetY = -1f
    /** While nothing is happening only the airplane is drawn. */
    var idle = false
    private var started = SystemClock.uptimeMillis()
    private var planeX = -1f
    private var planeY = -1f
    private var fromX = -1f
    private var fromY = -1f
    private var heading = -30f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val plane = Path()
    private val box = RectF()

    fun restart() {
        started = SystemClock.uptimeMillis()
        fromX = planeX
        fromY = planeY
        idle = false
        invalidate()
    }

    fun rest() {
        idle = true
        caption = ""
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        val w = width.toFloat()
        val h = height.toFloat()
        if (!idle) {
            paint.style = Paint.Style.STROKE
            for ((size, color) in listOf(18f to "#2231D8FF", 10f to "#5531D8FF", 3f to "#FF31D8FF")) {
                paint.strokeWidth = size * d
                paint.color = Color.parseColor(color)
                canvas.drawRoundRect(3 * d, 3 * d, w - 3 * d, h - 3 * d, 32 * d, 32 * d, paint)
            }
        }
        paint.style = Paint.Style.FILL

        if (caption.isNotBlank()) {
            paint.textSize = 15 * d
            paint.textAlign = Paint.Align.CENTER
            val text = caption.take(40)
            val half = paint.measureText(text) / 2 + 18 * d
            box.set(w / 2 - half, 48 * d, w / 2 + half, 90 * d)
            paint.color = Color.parseColor("#F00B1030")
            canvas.drawRoundRect(box, 21 * d, 21 * d, paint)
            paint.color = Color.WHITE
            canvas.drawText(text, w / 2, 74 * d, paint)
        }

        if (planeX < 0) {
            planeX = w - 60 * d
            planeY = h * 0.68f
        }
        if (fromX < 0) {
            fromX = planeX
            fromY = planeY
        }
        val flying = !idle && targetX >= 0
        var p = 1f
        var x = planeX
        var y = planeY
        if (flying) {
            p = min(1f, (SystemClock.uptimeMillis() - started) / 650f)
            val e = 1f - (1f - p) * (1f - p)
            val sx = fromX
            val sy = fromY
            val mx = (sx + targetX) / 2
            val my = min(sy, targetY) - 90 * d
            fun bx(k: Float) = (1 - k) * (1 - k) * sx + 2 * (1 - k) * k * mx + k * k * targetX
            fun by(k: Float) = (1 - k) * (1 - k) * sy + 2 * (1 - k) * k * my + k * k * targetY
            for (i in 1..16) {
                val k = e - i * 0.022f
                if (k < 0 || p >= 1f) break
                paint.color = Color.argb(200 - i * 12, 120, 220, 255)
                canvas.drawCircle(bx(k), by(k), (4f - i * 0.2f) * d, paint)
            }
            val k = e.coerceAtMost(0.98f)
            val angle = atan2(by(k + 0.02f) - by(k), bx(k + 0.02f) - bx(k))
            heading = Math.toDegrees(angle.toDouble()).toFloat()
            x = bx(e)
            y = by(e)
            planeX = x
            planeY = y
        }
        canvas.save()
        canvas.translate(x, y)
        canvas.rotate(heading)
        plane.reset()
        plane.moveTo(2 * d, 0f)
        plane.lineTo(-34 * d, -17 * d)
        plane.lineTo(-25 * d, 0f)
        plane.lineTo(-34 * d, 17 * d)
        plane.close()
        paint.color = Color.WHITE
        paint.setShadowLayer(10 * d, 0f, 0f, Color.parseColor("#31D8FF"))
        canvas.drawPath(plane, paint)
        paint.clearShadowLayer()
        paint.color = Color.parseColor("#9FC4E8")
        canvas.drawLine(-25 * d, 0f, 2 * d, 0f, paint.apply { strokeWidth = 2 * d })
        canvas.restore()
        if (p < 1f) postInvalidateOnAnimation()
    }
}
