package com.moj.assistant

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Presses, types and scrolls for the user. It acts only when the user says a command,
 * and nothing it sees on the screen leaves the phone.
 */
class ScreenService : AccessibilityService() {
    companion object {
        var instance: ScreenService? = null

        fun clean(text: String) = text.replace('ي', 'ی').replace('ك', 'ک').replace('\u200c', ' ').lowercase().trim()
    }

    private var pointer: PointerView? = null
    private val handler = Handler(Looper.getMainLooper())
    private val hide = Runnable { removePointer() }

    override fun onServiceConnected() {
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}
    override fun onInterrupt() {}

    override fun onDestroy() {
        removePointer()
        instance = null
        super.onDestroy()
    }

    // ---------- pointer overlay ----------

    fun show(caption: String, x: Float = -1f, y: Float = -1f) {
        val manager = getSystemService(WINDOW_SERVICE) as WindowManager
        handler.removeCallbacks(hide)
        val view = pointer ?: PointerView(this).also {
            val params = WindowManager.LayoutParams(
                -1, -1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            )
            params.alpha = 0.8f
            manager.addView(it, params)
            pointer = it
        }
        view.caption = caption
        view.targetX = x
        view.targetY = y
        view.restart()
        handler.postDelayed(hide, 1800)
    }

    private fun removePointer() {
        pointer?.let { (getSystemService(WINDOW_SERVICE) as WindowManager).removeView(it) }
        pointer = null
    }

    // ---------- finding things ----------

    fun nodes(): List<AccessibilityNodeInfo> {
        val found = ArrayList<AccessibilityNodeInfo>()
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 40 || found.size > 600) return
            if (node.isVisibleToUser) found.add(node)
            for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)
        }
        walk(rootInActiveWindow, 0)
        return found
    }

    private fun label(node: AccessibilityNodeInfo) =
        clean("${node.text ?: ""} ${node.contentDescription ?: ""}")

    private fun press(node: AccessibilityNodeInfo, caption: String) {
        val box = Rect()
        node.getBoundsInScreen(box)
        show(caption, box.exactCenterX(), box.exactCenterY())
        handler.postDelayed({
            var target: AccessibilityNodeInfo? = node
            while (target != null && !target.isClickable) target = target.parent
            if (target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) != true) {
                stroke(box.exactCenterX(), box.exactCenterY(), box.exactCenterX(), box.exactCenterY(), 60)
            }
        }, 700)
    }

    /** Presses one thing at once, for tasks that have several steps. */
    fun click(node: AccessibilityNodeInfo) {
        val box = Rect()
        node.getBoundsInScreen(box)
        show("", box.exactCenterX(), box.exactCenterY())
        handler.postDelayed({
            var target: AccessibilityNodeInfo? = node
            while (target != null && !target.isClickable) target = target.parent
            if (target?.performAction(AccessibilityNodeInfo.ACTION_CLICK) != true) {
                stroke(box.exactCenterX(), box.exactCenterY(), box.exactCenterX(), box.exactCenterY(), 60)
            }
        }, 700)
    }

    /** Replaces whatever is in a text field. */
    fun put(field: AccessibilityNodeInfo, text: String) {
        field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    /** Presses the first visible thing whose label contains one of the names. */
    fun tap(caption: String, vararg names: String): Boolean {
        val all = nodes()
        for (name in names.map { clean(it) }.filter { it.isNotBlank() }) {
            val match = all.firstOrNull { label(it) == name } ?: all.firstOrNull { label(it).contains(name) }
            if (match != null) {
                press(match, caption)
                return true
            }
        }
        return false
    }

    fun type(text: String): Boolean {
        val all = nodes()
        val field = rootInActiveWindow?.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)?.takeIf { it.isEditable }
            ?: all.firstOrNull { it.isEditable } ?: return false
        val box = Rect()
        field.getBoundsInScreen(box)
        show(text, box.exactCenterX(), box.exactCenterY())
        handler.postDelayed({
            field.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            val old = if (field.isShowingHintText) "" else field.text?.toString() ?: ""
            val args = Bundle()
            args.putCharSequence(
                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                if (old.isBlank()) text else "$old $text"
            )
            field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        }, 700)
        return true
    }

    fun read(): String = nodes().mapNotNull { (it.text ?: it.contentDescription)?.toString()?.trim() }
        .filter { it.isNotBlank() }.distinct().joinToString("، ").take(500)

    // ---------- gestures ----------

    private fun stroke(x1: Float, y1: Float, x2: Float, y2: Float, ms: Long) {
        val path = Path()
        path.moveTo(x1, y1)
        path.lineTo(x2, y2)
        dispatchGesture(
            GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build(),
            null, null
        )
    }

    fun scroll(down: Boolean) {
        val w = resources.displayMetrics.widthPixels.toFloat()
        val h = resources.displayMetrics.heightPixels.toFloat()
        show(if (down) "پایین" else "بالا")
        val from = if (down) h * 0.75f else h * 0.3f
        val to = if (down) h * 0.3f else h * 0.75f
        stroke(w / 2, from, w / 2, to, 280)
    }
}
