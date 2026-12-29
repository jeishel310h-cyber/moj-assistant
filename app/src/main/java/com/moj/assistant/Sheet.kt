package com.moj.assistant

import android.app.Activity
import android.app.Dialog
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView

/** A rounded panel at the bottom of the screen with separate round buttons. */
class Sheet(private val activity: Activity, title: String) {
    private val dialog = Dialog(activity)
    private val column = LinearLayout(activity)

    private fun dp(value: Int) = (value * activity.resources.displayMetrics.density).toInt()

    private fun shape(color: String, radius: Int) = GradientDrawable().apply {
        setColor(Color.parseColor(color))
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(1), Color.parseColor("#73B4D2FF"))
    }

    init {
        column.orientation = LinearLayout.VERTICAL
        column.layoutDirection = View.LAYOUT_DIRECTION_RTL
        column.background = shape("#F2121A45", 32)
        column.setPadding(dp(22), dp(20), dp(22), dp(14))
        text(title, 20f)
    }

    fun text(words: String, size: Float = 15f): TextView {
        val view = TextView(activity)
        view.text = words
        view.textSize = size
        view.setTextColor(Color.WHITE)
        view.gravity = Gravity.CENTER
        view.setPadding(0, dp(6), 0, dp(6))
        column.addView(view, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        return view
    }

    fun bar(): ProgressBar {
        val view = ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal)
        view.max = 100
        column.addView(view, ViewGroup.LayoutParams.MATCH_PARENT, dp(24))
        return view
    }

    fun button(words: String, color: String = "#CC3550C8", action: () -> Unit = {}) {
        val view = TextView(activity)
        view.text = words
        view.textSize = 15f
        view.setTextColor(Color.WHITE)
        view.gravity = Gravity.CENTER
        view.background = shape(color, 24)
        view.setOnClickListener {
            dialog.dismiss()
            action()
        }
        val params = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(48))
        params.topMargin = dp(10)
        column.addView(view, params)
    }

    fun show(closed: () -> Unit = {}) {
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        val frame = LinearLayout(activity)
        frame.setPadding(dp(12), 0, dp(12), dp(18))
        frame.addView(column, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.setContentView(frame)
        dialog.setOnDismissListener { closed() }
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            setGravity(Gravity.BOTTOM)
        }
    }
}
