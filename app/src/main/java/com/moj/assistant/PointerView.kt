package com.moj.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.atan2
import kotlin.math.min

/** Neon frame, a caption, numbers, and a paper airplane that flies to the thing being pressed. */
class PointerView(context: Context) : View(context) {
    var caption = ""
    var targetX = -1f
    var targetY = -1f
    /** While nothing is happening only the airplane is drawn. */
    var idle = false
    /** Places on the screen that are waiting for the user to say their number. */
    var numbers: List<Rect> = emptyList()
    private var started = SystemClock.uptimeMillis()
    private var planeX = -1f
    private var planeY = -1f
    private var fromX = -1f
    private var fromY = -1f
    private var heading = -35f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shape = Path()
    private val box = RectF()
    private val origin = IntArray(2)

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
            for ((size, color) in listOf(14f to "#1831D8FF", 8f to "#4031D8FF", 2f to "#E631D8FF")) {
                paint.strokeWidth = size * d
                paint.color = Color.parseColor(color)
                canvas.drawRoundRect(3 * d, 3 * d, w - 3 * d, h - 3 * d, 32 * d, 32 * d, paint)
            }
        }
        paint.style = Paint.Style.FILL

        // targets come in screen coordinates, the view may start a little lower
        getLocationOnScreen(origin)
        canvas.save()
        canvas.translate(-origin[0].toFloat(), -origin[1].toFloat())

        paint.textAlign = Paint.Align.CENTER
        paint.textSize = 13 * d
        numbers.forEachIndexed { i, place ->
            val x = (place.left + 13 * d)
            val y = (place.top + 13 * d)
            paint.color = Color.parseColor("#F03550C8")
            canvas.drawCircle(x, y, 12 * d, paint)
            paint.color = Color.WHITE
            canvas.drawText(persian(i + 1), x, y + 5 * d, paint)
        }

        if (caption.isNotBlank()) {
            paint.textSize = 15 * d
            val text = caption.take(40)
            val half = paint.measureText(text) / 2 + 18 * d
            box.set(w / 2 - half, 48 * d, w / 2 + half, 90 * d)
            paint.color = Color.parseColor("#F00B1030")
            canvas.drawRoundRect(box, 21 * d, 21 * d, paint)
            paint.color = Color.WHITE
            canvas.drawText(text, w / 2, 74 * d, paint)
        }

        if (planeX < 0) {
            planeX = w - 56 * d
            planeY = h * 0.68f
        }
        if (fromX < 0) {
            fromX = planeX
            fromY = planeY
        }
        val since = SystemClock.uptimeMillis() - started
        val flying = !idle && targetX >= 0
        var moving = false
        if (flying) {
            val p = min(1f, since / 650f)
            // slow start, fast middle, soft landing
            val e = p * p * (3 - 2 * p)
            val sx = fromX
            val sy = fromY
            val mx = (sx + targetX) / 2
            val my = min(sy, targetY) - 110 * d
            fun bx(k: Float) = (1 - k) * (1 - k) * sx + 2 * (1 - k) * k * mx + k * k * targetX
            fun by(k: Float) = (1 - k) * (1 - k) * sy + 2 * (1 - k) * k * my + k * k * targetY
            if (p < 1f) {
                paint.style = Paint.Style.STROKE
                paint.strokeCap = Paint.Cap.ROUND
                for (i in 0 until 18) {
                    val a = e - i * 0.018f
                    val b = a - 0.018f
                    if (b < 0) break
                    paint.strokeWidth = (5f - i * 0.25f) * d
                    paint.color = Color.argb(190 - i * 10, 110, 190, 255)
                    canvas.drawLine(bx(a), by(a), bx(b), by(b), paint)
                }
                paint.style = Paint.Style.FILL
                moving = true
            }
            val k = e.coerceIn(0.02f, 0.97f)
            heading = Math.toDegrees(atan2(by(k + 0.02f) - by(k), bx(k + 0.02f) - bx(k)).toDouble()).toFloat()
            planeX = bx(e)
            planeY = by(e)
            // two rings spread from the place that is being pressed
            if (since in 650L..1150L) {
                paint.style = Paint.Style.STROKE
                for (delay in listOf(0f, 0.3f)) {
                    val r = (since - 650) / 500f - delay
                    if (r < 0) continue
                    paint.strokeWidth = 3 * d
                    paint.color = Color.argb((230 * (1 - r)).toInt().coerceIn(0, 255), 120, 220, 255)
                    canvas.drawCircle(targetX, targetY, (8 + 34 * r) * d, paint)
                }
                paint.style = Paint.Style.FILL
            }
            if (since < 1150) moving = true
        }

        canvas.save()
        canvas.translate(planeX, planeY)
        canvas.rotate(heading)
        // the nose is at 0,0: a light upper wing, a darker lower wing and the fold between them
        paint.setShadowLayer(12 * d, 0f, 3 * d, Color.parseColor("#B031A8FF"))
        wing(canvas, d, -36f, -19f, -26f, -1f, "#FFFFFFFF", "#FFCDEBFF")
        paint.clearShadowLayer()
        wing(canvas, d, -34f, 15f, -26f, -1f, "#FF7FC4FF", "#FF5B7CF0")
        wing(canvas, d, -26f, -1f, -29f, 9f, "#FF3D4FB8", "#FF2C3A8C")
        canvas.restore()
        canvas.restore()
        if (moving) postInvalidateOnAnimation()
    }

    /** One triangle of the airplane: the nose and two more corners, given in dp. */
    private fun wing(canvas: Canvas, d: Float, x1: Float, y1: Float, x2: Float, y2: Float, near: String, far: String) {
        shape.reset()
        shape.moveTo(0f, 0f)
        shape.lineTo(x1 * d, y1 * d)
        shape.lineTo(x2 * d, y2 * d)
        shape.close()
        paint.color = Color.WHITE
        paint.shader = LinearGradient(
            0f, 0f, x1 * d, y1 * d, Color.parseColor(near), Color.parseColor(far), Shader.TileMode.CLAMP
        )
        canvas.drawPath(shape, paint)
        paint.shader = null
    }

    private fun persian(number: Int) = number.toString().map { '۰' + (it - '0') }.joinToString("")
}
