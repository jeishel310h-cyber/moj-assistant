package com.moj.assistant

import android.content.Intent
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.accessibility.AccessibilityNodeInfo

/**
 * A spoken conversation that opens a Telegram chat, reads it, types a message and
 * sends it. Nothing is ever sent without a clear "yes" from the user.
 */
class TelegramTask(private val say: (String) -> Unit) {
    private enum class Step { IDLE, WORKING, PICK, ASK_TEXT, CONFIRM }

    private class Row(val title: String, val node: AccessibilityNodeInfo)

    private val handler = Handler(Looper.getMainLooper())
    private var step = Step.IDLE
    private var app = ""
    private var name = ""
    private var text = ""
    private var chat = ""
    private var readOnly = false
    private var rows: List<Row> = emptyList()
    private val giveUp = Runnable { finish("کار تلگرام را رها کردم، چیزی نفرستادم") }

    /** While a message is being dictated, no part of it may run as a command. */
    val listening: Boolean
        get() = step != Step.IDLE

    private val send = Regex("""(?:^| )به (.+?) (?:یه )?پیام (?:بده|بفرست)(?: (?:بگو|که|بنویس))?(?: (.+))?$""")
    private val openChat = Regex("""(?:^| )چت (.+?)(?: رو| را)? (?:باز|واز|بخون|بخوان)""")
    private val readChat = Regex("""(?:^| )پیام(?: های| ها)? (.+?)(?: رو| را)? (?:بخون|بخوان)""")

    /** Returns true when the sentence belongs to this task. */
    fun hear(t: String, telegram: () -> String?): Boolean {
        if (step != Step.IDLE && t in listOf("لغو", "لغو کن", "ولش کن", "بی خیال", "بیخیال", "نه ولش کن")) {
            cancel()
            say("باشه، ولش کردم")
            return true
        }
        when (step) {
            Step.WORKING -> return true
            Step.PICK -> {
                idle()
                val index = listOf("اول", "دوم", "سوم").indexOfFirst { t.startsWith(it) }
                val chosen = rows.getOrNull(index) ?: rows.singleOrNull { it.title == t }
                if (chosen == null) say("بگو اولی، دومی یا سومی. یا بگو لغو") else open(chosen)
                return true
            }
            Step.ASK_TEXT -> {
                idle()
                text = t
                write()
                return true
            }
            Step.CONFIRM -> {
                idle()
                when (t) {
                    "بله", "آره", "اره", "بفرست", "بله بفرست", "آره بفرست" -> deliver()
                    "نه", "خیر", "نفرست", "نه نفرست" -> {
                        field()?.let { ScreenService.instance?.put(it, "") }
                        finish("باشه، نفرستادم")
                    }
                    else -> say("بفرستم؟ بگو بله یا نه")
                }
                return true
            }
            Step.IDLE -> {}
        }
        val message = send.find(t)
        val reading = openChat.find(t) ?: readChat.find(t)
        if (message == null && reading == null) return false
        if (ScreenService.instance == null) {
            say("اول کنترل صفحه را از داخل برنامه روشن کن")
            return true
        }
        val found = telegram()
        if (found == null) {
            say("تلگرام را روی گوشی پیدا نکردم")
            return true
        }
        app = found
        readOnly = message == null
        name = (message ?: reading)!!.groupValues[1].removeSuffix(" رو").removeSuffix(" را").trim()
        text = message?.groupValues?.get(2)?.trim() ?: ""
        start()
        return true
    }

    fun cancel() {
        handler.removeCallbacksAndMessages(null)
        step = Step.IDLE
        rows = emptyList()
    }

    private fun finish(words: String) {
        cancel()
        say(words)
    }

    private fun idle() {
        handler.removeCallbacks(giveUp)
        handler.postDelayed(giveUp, 90_000)
    }

    // ---------- looking at the screen ----------

    private fun nodes(): List<AccessibilityNodeInfo> {
        val service = ScreenService.instance ?: return emptyList()
        if (service.rootInActiveWindow?.packageName?.toString() != app) return emptyList()
        return service.nodes()
    }

    private fun label(node: AccessibilityNodeInfo) =
        ScreenService.clean("${node.text ?: ""} ${node.contentDescription ?: ""}")

    private fun box(node: AccessibilityNodeInfo) = Rect().also { node.getBoundsInScreen(it) }

    private fun field() = nodes().lastOrNull { it.isEditable }

    private fun button(vararg names: String) = nodes().firstOrNull { label(it) in names }

    /** Looks again every half second until the thing shows up, for at most eight seconds. */
    private fun <T : Any> waitFor(problem: String, tries: Int = 16, look: () -> T?, then: (T) -> Unit) {
        handler.postDelayed({
            val found = look()
            when {
                found != null -> then(found)
                tries > 1 -> waitFor(problem, tries - 1, look, then)
                else -> finish(problem)
            }
        }, 500)
    }

    // ---------- the steps ----------

    private fun start() {
        val service = ScreenService.instance ?: return
        val intent = service.packageManager.getLaunchIntentForPackage(app) ?: return finish("تلگرام باز نشد")
        cancel()
        step = Step.WORKING
        say("دنبال $name می‌گردم")
        service.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        waitFor("دکمه‌ی جستجوی تلگرام را پیدا نکردم", look = { button("search", "جستجو", "جست‌وجو", "جست وجو") }) {
            ScreenService.instance?.click(it)
            search(name)
        }
    }

    private fun search(query: String) {
        waitFor("جای جستجو باز نشد", look = { field() }) { input ->
            ScreenService.instance?.put(input, query)
            // give the results time to arrive
            handler.postDelayed({ results(query) }, 2500)
        }
    }

    private fun results(query: String) {
        val top = field()?.let { box(it).bottom } ?: return finish("صفحه‌ی جستجو بسته شد")
        rows = nodes()
            .filter { !it.isEditable && box(it).top >= top && label(it).contains(query) }
            .map { Row(label(it).lineSequence().first().take(40).trim(), it) }
            .distinctBy { box(it.node).top }
        // "مامانم" is usually saved as "مامان"
        val shorter = query.removeSuffix("م")
        when {
            rows.isEmpty() && shorter != query && shorter.length > 1 -> search(shorter)
            rows.isEmpty() -> finish("$name را در تلگرام پیدا نکردم")
            rows.size == 1 -> open(rows.first())
            else -> {
                rows = rows.take(3)
                step = Step.PICK
                idle()
                val order = listOf("اولی", "دومی", "سومی")
                say("چند مورد هست. " + rows.mapIndexed { i, row -> "${order[i]} ${row.title}" }.joinToString("، ") + ". کدام؟")
            }
        }
    }

    private fun open(row: Row) {
        step = Step.WORKING
        chat = row.title
        ScreenService.instance?.click(row.node)
        handler.postDelayed({
            waitFor("چت باز نشد", look = { field()?.takeIf { sendHere() } }) { read() }
        }, 800)
    }

    /** True when the field at the bottom belongs to a chat, not to the search page. */
    private fun sendHere(): Boolean {
        val height = ScreenService.instance?.resources?.displayMetrics?.heightPixels ?: return false
        return field()?.let { box(it).top > height / 2 } == true
    }

    private fun header(): String {
        val height = ScreenService.instance?.resources?.displayMetrics?.heightPixels ?: return ""
        return nodes().filter { box(it).bottom < height * 0.16 }.joinToString(" ") { label(it) }
    }

    private fun read() {
        val input = field() ?: return finish("چت بسته شد")
        val height = ScreenService.instance?.resources?.displayMetrics?.heightPixels ?: return cancel()
        val last = nodes()
            .filter { box(it).top > height * 0.12 && box(it).bottom <= box(input).top && label(it).length > 1 }
            .map { label(it).take(200) }
            .distinct()
            .takeLast(3)
        val messages = if (last.isEmpty()) "نتوانستم پیام‌ها را بخوانم" else "آخرین پیام‌ها: " + last.joinToString("، ")
        when {
            readOnly -> finish("چت $chat. $messages")
            text.isBlank() -> {
                step = Step.ASK_TEXT
                idle()
                say("چت $chat. $messages. چه بنویسم؟")
            }
            else -> write()
        }
    }

    private fun write() {
        val input = field() ?: return finish("جای نوشتن پیدا نکردم")
        step = Step.WORKING
        ScreenService.instance?.put(input, text)
        handler.postDelayed({
            step = Step.CONFIRM
            idle()
            say("برای $chat نوشتم: $text. بفرستم؟")
        }, 700)
    }

    private fun deliver() {
        // the same chat must still be open with the same words in it
        val input = field()
        if (input == null || !sendHere() || !header().contains(chat.take(8)) ||
            ScreenService.clean(input.text?.toString() ?: "") != ScreenService.clean(text)
        ) return finish("صفحه عوض شده، برای اطمینان نفرستادم")
        val send = button("send", "ارسال", "فرستادن") ?: return finish("دکمه‌ی ارسال را پیدا نکردم، خودت بزن")
        step = Step.WORKING
        ScreenService.instance?.click(send)
        handler.postDelayed({
            val left = field()?.let { if (it.isShowingHintText) "" else it.text?.toString() }
            val gone = left != null && ScreenService.clean(left) != ScreenService.clean(text)
            finish(if (gone) "فرستادم" else "مطمئن نیستم فرستاده شده باشد، نگاه کن")
        }, 1500)
    }
}
