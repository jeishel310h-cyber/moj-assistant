package com.moj.assistant

import android.Manifest
import android.accessibilityservice.AccessibilityService
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Handler
import android.os.Looper
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.provider.AlarmClock
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowManager
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import java.io.File
import java.util.Calendar
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.abs

/** Keeps listening after the user leaves the app, and shows the small side tab. */
class AssistantService : Service(), RecognitionListener {
    companion object {
        var instance: AssistantService? = null
        var onChange: (() -> Unit)? = null
        var appVisible = false
        const val CAMERA_MODE = "camera_mode"
    }

    var on = true
        private set
    var muted = false
        private set
    var status = "در حال آماده‌شدن…"
        private set
    var heard = ""
        private set
    var said = ""
        private set
    val listening get() = on && speech != null

    private var model: Model? = null
    private var speech: SpeechService? = null
    private var recognizer: Recognizer? = null
    private var tts: TextToSpeech? = null
    private var canSpeak = false
    private var tab: SideTab? = null
    private var destroyed = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        foreground()
        setupVoice()
        loadModel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") stopSelf()
        return START_NOT_STICKY
    }

    private fun foreground() {
        val manager = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(NotificationChannel("listen", "دستیار", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, AssistantService::class.java).setAction("stop"), PendingIntent.FLAG_IMMUTABLE
        )
        val notification = Notification.Builder(this, "listen")
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Baby AI روشن است")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "خاموش کردن", stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= 30) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(1, notification)
        }
    }

    fun toggleOn() {
        on = !on
        if (on) listen() else stopListening()
        status = if (on) "دارم گوش می‌دم…" else "Baby AI خاموش است"
        updateTab()
        changed()
    }

    fun toggleMute() {
        muted = !muted
        if (muted) {
            tts?.stop()
            speech?.setPause(false)
        }
        changed()
    }

    private fun changed() {
        onChange?.invoke()
    }

    // ---------- side tab ----------

    fun updateTab() {
        val wanted = !appVisible && on && Settings.canDrawOverlays(this)
        val manager = getSystemService(WINDOW_SERVICE) as WindowManager
        if (!wanted) {
            tab?.let { manager.removeView(it) }
            tab = null
            return
        }
        if (tab != null) return
        val density = resources.displayMetrics.density
        val view = SideTab(this)
        val params = WindowManager.LayoutParams(
            (92 * density).toInt(), (46 * density).toInt(),
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
            PixelFormat.TRANSLUCENT
        )
        params.gravity = Gravity.LEFT or Gravity.CENTER_VERTICAL
        var startY = 0
        var touchY = 0f
        var moved = false
        view.setOnTouchListener { v, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    startY = params.y
                    touchY = event.rawY
                    moved = false
                }
                MotionEvent.ACTION_MOVE -> {
                    val delta = event.rawY - touchY
                    if (abs(delta) > 8 * density) moved = true
                    if (moved) {
                        params.y = startY + delta.toInt()
                        manager.updateViewLayout(v, params)
                    }
                }
                MotionEvent.ACTION_UP -> if (!moved) openApp(null)
            }
            true
        }
        manager.addView(view, params)
        tab = view
    }

    private fun openApp(cameraMode: Int?) {
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (cameraMode != null) intent.putExtra(CAMERA_MODE, cameraMode)
        startActivity(intent)
    }

    // ---------- speech ----------

    private fun loadModel() {
        thread {
            try {
                val dir = File(filesDir, "model")
                val done = File(filesDir, "model.ok")
                if (!done.exists()) {
                    dir.deleteRecursively()
                    copyAssets("model", dir)
                    done.createNewFile()
                }
                val loaded = Model(dir.absolutePath)
                mainExecutor.execute {
                    if (destroyed) {
                        loaded.close()
                    } else {
                        model = loaded
                        status = "دارم گوش می‌دم…"
                        listen()
                        changed()
                    }
                }
            } catch (e: Exception) {
                mainExecutor.execute {
                    status = "مدل صدا بارگذاری نشد"
                    changed()
                }
            }
        }
    }

    private fun copyAssets(path: String, target: File) {
        val children = assets.list(path) ?: emptyArray()
        if (children.isEmpty()) {
            target.parentFile?.mkdirs()
            assets.open(path).use { input -> target.outputStream().use { input.copyTo(it) } }
        } else {
            target.mkdirs()
            for (child in children) copyAssets("$path/$child", File(target, child))
        }
    }

    private fun listen() {
        val loaded = model ?: return
        if (!on || speech != null) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        try {
            val r = Recognizer(loaded, 16000f)
            recognizer = r
            speech = SpeechService(r, 16000f).also { it.startListening(this) }
        } catch (e: Exception) {
            status = "میکروفون باز نشد"
        }
    }

    private fun stopListening() {
        speech?.stop()
        speech?.shutdown()
        speech = null
        recognizer?.close()
        recognizer = null
    }

    override fun onPartialResult(hypothesis: String?) {
        val words = JSONObject(hypothesis ?: return).optString("partial")
        if (words.isNotBlank()) {
            heard = words
            changed()
        }
    }

    override fun onResult(hypothesis: String?) {
        val words = JSONObject(hypothesis ?: return).optString("text")
        if (words.isBlank()) return
        heard = words
        handle(words)
        changed()
    }

    override fun onFinalResult(hypothesis: String?) {}
    override fun onTimeout() {}
    override fun onError(exception: Exception?) {
        stopListening()
        status = "خطای میکروفون"
        changed()
    }

    private fun setupVoice() {
        tts = TextToSpeech(this) { code ->
            if (code == TextToSpeech.SUCCESS) {
                val result = tts?.setLanguage(Locale("fa", "IR")) ?: TextToSpeech.LANG_NOT_SUPPORTED
                canSpeak = result >= TextToSpeech.LANG_AVAILABLE
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onDone(id: String?) = mainExecutor.execute { speech?.setPause(false) }
                    @Deprecated("Deprecated in Java")
                    override fun onError(id: String?) = mainExecutor.execute { speech?.setPause(false) }
                })
            }
        }
    }

    private fun answer(words: String) {
        said = words
        if (!appVisible) ScreenService.instance?.let { if (words != "نوشتم" && words != "فرستادم") it.show(words) }
        if (canSpeak && !muted) {
            // do not listen to our own voice
            speech?.setPause(true)
            tts?.speak(words, TextToSpeech.QUEUE_FLUSH, null, "answer")
        }
        changed()
    }

    // ---------- commands ----------

    private fun handle(raw: String) {
        val t = ScreenService.clean(raw)
        val tokens = t.split(" ")
        fun has(vararg words: String) = words.any { t.contains(it) }
        fun word(vararg words: String) = words.any { it in tokens }
        val open = has("باز", "روشن") || word("برو")
        val close = has("ببند", "خاموش", "قطع")
        ToneGenerator(AudioManager.STREAM_MUSIC, 40).let { tone ->
            tone.startTone(ToneGenerator.TONE_PROP_BEEP, 80)
            Handler(Looper.getMainLooper()).postDelayed({ tone.release() }, 200)
        }

        val typed = listOf("بنویس", "تایپ کن").firstOrNull { t.startsWith("$it ") }
        when {
            typed != null -> screen { s ->
                val text = t.removePrefix(typed).trim()
                if (s.type(text)) answer("نوشتم") else answer("جای نوشتن پیدا نکردم، اول رویش بزن")
            }
            t == "بفرست" || t == "ارسال کن" || t == "ارسال" -> screen { s ->
                if (s.tap("ارسال", "send", "ارسال", "فرستادن")) answer("فرستادم") else answer("دکمه ارسال پیدا نشد")
            }
            word("پایین") || has("بعدی") -> screen { it.scroll(true) }
            word("بالا") || has("قبلی") -> screen { it.scroll(false) }
            word("برگرد") -> screen { it.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) }
            has("صفحه اصلی", "برو خونه") -> screen { it.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME) }
            has("برنامه های اخیر") -> screen { it.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS) }
            has("اعلان") -> screen { it.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS) }
            has("صفحه رو بخون", "صفحه را بخوان", "بخونش") -> screen { answer(it.read().ifBlank { "چیزی برای خواندن نیست" }) }
            has("لایک", "پسند") -> screen { s ->
                if (!s.tap("لایک", "like", "پسندیدن", "پسند", "لایک")) answer("دکمه لایک پیدا نشد")
            }
            has("بزن روی", "کلیک کن روی") || (t.startsWith("روی ") && t.endsWith(" بزن")) -> screen { s ->
                val name = t.replace("بزن روی", "").replace("کلیک کن روی", "").removePrefix("روی ").removeSuffix(" بزن").trim()
                if (!s.tap(name, name)) answer("$name را روی صفحه پیدا نکردم")
            }
            has("دوربین") && close -> {
                openApp(0)
                answer("دوربین بسته شد")
            }
            has("دوربین") && has("جلو", "سلفی") -> {
                openApp(2)
                answer("دوربین جلو")
            }
            has("دوربین") -> {
                openApp(1)
                answer("دوربین عقب")
            }
            has("باتری", "شارژ") -> {
                val manager = getSystemService(BATTERY_SERVICE) as BatteryManager
                val percent = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                answer("باتری $percent درصد است")
            }
            has("ساعت") && open -> launch(Intent(AlarmClock.ACTION_SHOW_ALARMS), "ساعت")
            has("ساعت") -> {
                val now = Calendar.getInstance()
                val minute = now.get(Calendar.MINUTE).toString().padStart(2, '0')
                answer("ساعت ${now.get(Calendar.HOUR_OF_DAY)}:$minute است")
            }
            has("تنظیمات") && open -> launch(Intent(Settings.ACTION_SETTINGS), "تنظیمات")
            has("جستجو کن", "سرچ کن") -> {
                val query = t.replace("جستجو کن", "").replace("سرچ کن", "").trim()
                val url = "https://www.google.com/search?q=" + Uri.encode(query)
                launch(Intent(Intent.ACTION_VIEW, Uri.parse(url)), "جستجو")
            }
            open -> openByName(t)
            else -> askAi(raw)
        }
    }

    private fun screen(action: (ScreenService) -> Unit) {
        val service = ScreenService.instance
        if (service == null) answer("اول کنترل صفحه را از داخل برنامه روشن کن") else action(service)
    }

    private fun openByName(t: String) {
        val known = listOf(
            "تلگرام" to "org.telegram.messenger", "اینستا" to "com.instagram.android",
            "واتس" to "com.whatsapp", "یوتیوب" to "com.google.android.youtube",
            "کروم" to "com.android.chrome", "مرورگر" to "com.android.chrome"
        )
        known.firstOrNull { t.contains(it.first) }?.let { return app(it.second, it.first) }
        val name = t.split(" ").filter { it !in listOf("باز", "کن", "رو", "را", "برنامه", "روشن", "برو", "تو") }
            .joinToString(" ")
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val match = packageManager.queryIntentActivities(launcher, 0).firstOrNull {
            name.isNotBlank() && ScreenService.clean(it.loadLabel(packageManager).toString()).contains(name)
        }
        if (match != null) app(match.activityInfo.packageName, name) else askAi(t)
    }

    private fun askAi(words: String) {
        val key = AiClient.key(this)
        if (key.isBlank()) {
            answer("برای جواب دادن به این، کلید هوش مصنوعی را در برنامه وارد کن")
            return
        }
        said = "دارم فکر می‌کنم…"
        changed()
        thread {
            val result = AiClient.ask(key, words)
            mainExecutor.execute { if (!destroyed && on) answer(result) }
        }
    }

    private fun app(packageName: String, name: String) {
        val intent = packageManager.getLaunchIntentForPackage(packageName)
        if (intent == null) answer("$name نصب نیست") else launch(intent, name)
    }

    private fun launch(intent: Intent, name: String) {
        try {
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            answer("$name را باز می‌کنم")
        } catch (e: Exception) {
            answer("$name باز نشد")
        }
    }

    override fun onDestroy() {
        destroyed = true
        on = false
        updateTab()
        stopListening()
        tts?.shutdown()
        model?.close()
        instance = null
        changed()
        super.onDestroy()
    }
}
