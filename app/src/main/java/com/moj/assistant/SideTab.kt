package com.moj.assistant

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.sin

/** The small tab on the side of the phone: a water drop and voice bars, no text. */
class SideTab(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        val t = SystemClock.uptimeMillis() / 1000f
        val w = width.toFloat()
        val h = height.toFloat()
        val r = 22 * d

        paint.shader = LinearGradient(
            0f, 0f, w, h,
            intArrayOf(Color.parseColor("#3EE8FF"), Color.parseColor("#8A5CFF"), Color.parseColor("#FF4FC3")),
            null, Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(-r, 0f, w, h, r, r, paint)
        paint.shader = null
        paint.color = Color.parseColor("#0E1434")
        canvas.drawRoundRect(-r, 2 * d, w - 2 * d, h - 2 * d, r - 2 * d, r - 2 * d, paint)

        paint.color = Color.parseColor("#2A8CFF")
        canvas.drawCircle(w / 2, 36 * d + sin(t * 2f) * 2 * d, 17 * d, paint)
        paint.color = Color.parseColor("#AAFFFFFF")
        canvas.drawCircle(w / 2 - 6 * d, 30 * d + sin(t * 2f) * 2 * d, 4 * d, paint)

        val heights = floatArrayOf(8f, 13f, 17f, 12f, 7f)
        paint.color = Color.parseColor("#9FE8FF")
        for (i in heights.indices) {
            val bar = heights[i] * d * (0.6f + 0.4f * sin(t * 6f + i))
            val x = w / 2 + (i - 2) * 6 * d
            canvas.drawRoundRect(x - 1.5f * d, 78 * d - bar / 2, x + 1.5f * d, 78 * d + bar / 2, 2 * d, 2 * d, paint)
        }
        postInvalidateDelayed(50)
    }
}
