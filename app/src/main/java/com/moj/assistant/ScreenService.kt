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
    private var staying = false
    private val hide = Runnable { if (staying) pointer?.rest() else removePointer() }

    /** Keeps the airplane on the screen for as long as the assistant is on. */
    fun stay(on: Boolean) {
        if (staying == on) return
        staying = on
        handler.removeCallbacks(hide)
        if (!on) return removePointer()
        overlay().rest()
    }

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

    private fun overlay(): PointerView = pointer ?: PointerView(this).also {
        val params = WindowManager.LayoutParams(
            -1, -1, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        )
        params.alpha = 0.8f
        (getSystemService(WINDOW_SERVICE) as WindowManager).addView(it, params)
        pointer = it
    }

    fun show(caption: String, x: Float = -1f, y: Float = -1f) {
        handler.removeCallbacks(hide)
        val view = overlay()
        view.caption = caption
        view.targetX = x
        view.targetY = y
        view.restart()
        handler.postDelayed(hide, 1800)
    }

    // ---------- numbers ----------

    private var numbered: List<AccessibilityNodeInfo> = emptyList()
    private val forget = Runnable {
        numbered = emptyList()
        pointer?.numbers = emptyList()
        if (staying) pointer?.invalidate() else removePointer()
    }

    val hasNumbers get() = numbered.isNotEmpty()

    /** Writes a number on everything that can be pressed, for buttons with no name. */
    fun number(): Int {
        val places = ArrayList<Rect>()
        val found = ArrayList<AccessibilityNodeInfo>()
        val screen = resources.displayMetrics.widthPixels
        for (node in nodes()) {
            if (!node.isClickable && !node.isEditable) continue
            val box = Rect()
            node.getBoundsInScreen(box)
            if (box.width() <= 0 || box.height() <= 0) continue
            // a whole list or page behind the buttons is not a button
            if (box.width() >= screen && box.height() > screen) continue
            if (places.any { kotlin.math.abs(it.left - box.left) < 20 && kotlin.math.abs(it.top - box.top) < 20 }) continue
            places.add(box)
            found.add(node)
            if (found.size == 40) break
        }
        clearNumbers()
        handler.removeCallbacks(hide)
        numbered = found
        overlay().numbers = places
        overlay().rest()
        handler.postDelayed(forget, 40_000)
        return found.size
    }

    private fun clearNumbers() {
        handler.removeCallbacks(forget)
        numbered = emptyList()
        pointer?.numbers = emptyList()
    }

    fun pressNumber(number: Int): Boolean {
        val node = numbered.getOrNull(number - 1) ?: return false
        node.refresh()
        press(node, "")
        return true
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
        clearNumbers()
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
        clearNumbers()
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

    /** Like [tap], but forgives a letter that the speech recognition added or changed. */
    fun tapLike(said: String): Boolean {
        val forms = listOf(said, said.removeSuffix("ی"), said.removeSuffix("و"), said.removeSuffix("ه")).distinct()
            .filter { it.length > 1 }
        if (tap(said, *forms.toTypedArray())) return true
        if (said.length < 4) return false
        val match = nodes().firstOrNull { node ->
            label(node).split(" ").any { it.length >= 4 && close(it, said) }
        } ?: return false
        press(match, said)
        return true
    }

    /** Looks further down the page when the thing is not on the screen yet. */
    fun find(said: String, turns: Int = 3, missing: () -> Unit) {
        if (tapLike(said)) return
        if (turns == 0) return missing()
        scroll(true)
        handler.postDelayed({ find(said, turns - 1, missing) }, 1100)
    }

    /** True when the two words differ by one letter at most. */
    private fun close(a: String, b: String): Boolean {
        if (kotlin.math.abs(a.length - b.length) > 1) return false
        var start = 0
        while (start < a.length && start < b.length && a[start] == b[start]) start++
        var end = 0
        while (end < a.length - start && end < b.length - start && a[a.length - 1 - end] == b[b.length - 1 - end]) end++
        return a.length - start - end <= 1 && b.length - start - end <= 1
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
        clearNumbers()
        show(if (down) "پایین" else "بالا")
        val from = if (down) h * 0.75f else h * 0.3f
        val to = if (down) h * 0.3f else h * 0.75f
        stroke(w / 2, from, w / 2, to, 280)
    }

    /** The finger moves to the said side. */
    fun swipe(left: Boolean) {
        val w = resources.displayMetrics.widthPixels.toFloat()
        val h = resources.displayMetrics.heightPixels.toFloat()
        clearNumbers()
        show(if (left) "چپ" else "راست")
        val from = if (left) w * 0.85f else w * 0.15f
        stroke(from, h / 2, w - from, h / 2, 250)
    }
}
