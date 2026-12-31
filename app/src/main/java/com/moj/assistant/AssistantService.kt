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
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.PixelFormat
import android.net.Uri
import android.provider.ContactsContract
import android.os.BatteryManager
import android.os.Build
import android.os.IBinder
import android.provider.AlarmClock
import android.provider.Settings
import android.telecom.TelecomManager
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
    private var voice: VoiceBox? = null
    private var voiceProblem: String? = null
    private val quick = Handler(Looper.getMainLooper())
    private var partial = ""
    private var lastDone = ""
    private var lastDoneAt = 0L
    private var tab: SideTab? = null
    private var destroyed = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        instance = this
        foreground()
        voice = VoiceBox(this) { problem ->
            voiceProblem = problem
            status = problem
            changed()
        }
        loadModel()
        watchInstalls()
    }

    // says the name of an app as soon as it is installed
    private val installs = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
            val added = intent.data?.schemeSpecificPart ?: return
            quickInstall.postDelayed({
                remember()
                val app = installedApps().firstOrNull { it.first == added }
                if (app != null && on && !destroyed) answer("برنامه‌ی ${app.second} نصب شد")
            }, 1000)
        }
    }
    private val quickInstall = Handler(Looper.getMainLooper())

    private fun remember(): List<Pair<String, String>> {
        val store = getSharedPreferences("apps", MODE_PRIVATE)
        val apps = installedApps()
        val before = store.getStringSet("known", null)
        store.edit().putStringSet("known", apps.map { it.first }.toSet()).apply()
        return if (before == null) emptyList() else apps.filter { it.first !in before }
    }

    private fun watchInstalls() {
        val missed = remember()
        if (missed.isNotEmpty()) quickInstall.postDelayed({
            if (!destroyed && on) answer("تازه نصب کردی: " + missed.take(3).joinToString(" و ") { it.second })
        }, 9000)
        val filter = IntentFilter(Intent.ACTION_PACKAGE_ADDED)
        filter.addDataScheme("package")
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(installs, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(installs, filter)
        }
    }

    private fun newestApps(): String {
        val newest = installedApps().mapNotNull { app ->
            try {
                app.second to packageManager.getPackageInfo(app.first, 0).firstInstallTime
            } catch (e: PackageManager.NameNotFoundException) {
                null
            }
        }.sortedByDescending { it.second }.take(3).map { it.first }
        if (newest.isEmpty()) return "برنامه‌ای پیدا نکردم"
        return "آخرین برنامه‌ای که نصب کردی ${newest.first()} است" +
            if (newest.size > 1) "، قبلش ${newest.drop(1).joinToString(" و ")}" else ""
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
        if (!on) {
            telegram.cancel()
            agent.cancel()
        }
        if (on) listen() else stopListening()
        status = if (on) "دارم گوش می‌دم…" else "Baby AI خاموش است"
        updateTab()
        changed()
    }

    fun toggleMute() {
        muted = !muted
        if (muted) {
            voice?.stop()
            speech?.setPause(false)
        }
        changed()
    }

    private fun changed() {
        onChange?.invoke()
    }

    // ---------- side tab ----------

    fun updateTab() {
        ScreenService.instance?.stay(on)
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
            (108 * density).toInt(), (66 * density).toInt(),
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
                // during a call, a tap on the tab hangs up
                MotionEvent.ACTION_UP -> if (!moved) { if (inCall()) hangUp() else openApp(null) }
            }
            true
        }
        manager.addView(view, params)
        tab = view
    }

    private fun inCall(): Boolean {
        val mode = (getSystemService(AUDIO_SERVICE) as AudioManager).mode
        return mode == AudioManager.MODE_IN_CALL
    }

    @Suppress("DEPRECATION")
    private fun hangUp() {
        if (checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) != PackageManager.PERMISSION_GRANTED) {
            return answer("اجازه‌ی قطع تماس داده نشده")
        }
        val ended = (getSystemService(TELECOM_SERVICE) as TelecomManager).endCall()
        answer(if (ended) "تماس قطع شد" else "تماسی برای قطع کردن نبود")
    }

    private fun openApp(cameraMode: Int?) {
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        if (cameraMode != null) intent.putExtra(CAMERA_MODE, cameraMode)
        (ScreenService.instance ?: this).startActivity(intent)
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
                        status = voiceProblem ?: "دارم گوش می‌دم…"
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
        if (words.isBlank() || words == partial) return
        partial = words
        heard = words
        changed()
        quick.removeCallbacksAndMessages(null)
        // a finished command is done right away, without waiting for silence
        if (!telegram.listening && !agent.listening && isShortCommand(words)) quick.postDelayed({
            run(words)
            speech?.reset()
        }, 450)
    }

    override fun onResult(hypothesis: String?) {
        val words = JSONObject(hypothesis ?: return).optString("text")
        quick.removeCallbacksAndMessages(null)
        partial = ""
        if (words.isBlank()) return
        heard = words
        run(words)
        changed()
    }

    private fun isShortCommand(words: String): Boolean {
        val t = ScreenService.clean(words)
        if (t.startsWith("بنویس") || t.startsWith("تایپ")) return false
        return listOf(
            "باز کن", "واز کن", "وا کن", "ببند", "برو پایین", "برو بالا", "برگرد", "بفرست",
            "تماس بگیر", "زنگ بزن", "صفحه اصلی", "لایک کن", "خاموش کن", "روشن کن", "قطع کن", "بیا بیرون"
        ).any { t.endsWith(it) }
    }

    private fun run(words: String) {
        // the same sentence can arrive twice: once early and once at the end
        val now = System.currentTimeMillis()
        if (words == lastDone && now - lastDoneAt < 2500) return
        lastDone = words
        lastDoneAt = now
        partial = ""
        handle(words)
    }

    override fun onFinalResult(hypothesis: String?) {}
    override fun onTimeout() {}
    override fun onError(exception: Exception?) {
        stopListening()
        status = "خطای میکروفون"
        changed()
    }

    private fun answer(words: String) {
        said = words
        if (!appVisible) ScreenService.instance?.let { if (words != "نوشتم" && words != "فرستادم") it.show(words) }
        speak(words)
        changed()
    }

    private fun speak(words: String) {
        if (muted || inCall()) return
        // do not listen to our own voice
        speech?.setPause(true)
        voice?.speak(words) {
            speech?.reset()
            speech?.setPause(false)
        }
    }

    // ---------- commands ----------

    private fun handle(raw: String) {
        val t = ScreenService.clean(raw)
        val tokens = t.split(" ")
        fun has(vararg words: String) = words.any { t.contains(it) }
        fun word(vararg words: String) = words.any { it in tokens }
        val open = has("باز", "روشن", "واز") || word("برو", "وا")
        val close = has("ببند", "خاموش", "قطع")
        try {
            val tone = ToneGenerator(AudioManager.STREAM_MUSIC, 40)
            tone.startTone(ToneGenerator.TONE_PROP_BEEP, 80)
            Handler(Looper.getMainLooper()).postDelayed({ tone.release() }, 200)
        } catch (e: RuntimeException) {
        }

        val numbers = ScreenService.instance?.takeIf { it.hasNumbers }
        val chosen = if (numbers != null) spokenNumber(tokens) else null
        if (numbers != null && chosen != null) {
            if (!numbers.pressNumber(chosen)) answer("این شماره روی صفحه نیست")
            return
        }
        if (agent.hear(t)) return
        if (telegram.hear(t) { telegramApp() }) return
        // a job inside an app, as opposed to only opening it
        if (tokens.size >= 5 && has("برو تو", "برو داخل", "داخل برنامه", "با کلود", "با کلاد")) return agent.start(raw)

        val typed = listOf("بنویس", "تایپ کن").firstOrNull { t.startsWith("$it ") }
        when {
            typed != null -> screen { s ->
                val text = t.removePrefix(typed).trim()
                if (s.type(text)) answer("نوشتم") else answer("جای نوشتن پیدا نکردم، اول رویش بزن")
            }
            has("نصب") && has("تازه", "جدید", "آخر", "چی ", "چه ") -> answer(newestApps())
            t == "بفرست" || t == "ارسال کن" || t == "ارسال" -> screen { s ->
                if (s.tap("ارسال", "send", "ارسال", "فرستادن")) answer("فرستادم") else answer("دکمه ارسال پیدا نشد")
            }
            has("شماره") && !has("گیر", "تماس", "زنگ") -> screen { s ->
                if (s.number() == 0) answer("چیزی برای زدن پیدا نکردم") else answer("شماره را بگو")
            }
            word("پایین") || has("بعدی") -> screen { it.scroll(true) }
            word("بالا") || has("قبلی") -> screen { it.scroll(false) }
            word("چپ") -> screen { it.swipe(true) }
            word("راست") -> screen { it.swipe(false) }
            word("برگرد") -> screen { it.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) }
            has("صفحه اصلی", "برو خونه", "بیا بیرون", "برو بیرون", "خارج شو") -> screen { it.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME) }
            has("برنامه های اخیر") -> screen { it.performGlobalAction(AccessibilityService.GLOBAL_ACTION_RECENTS) }
            has("اعلان") -> screen { it.performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS) }
            has("صفحه") && has("نظر", "چی میبینی", "چی می بینی", "توضیح") -> opinion(raw)
            has("صفحه رو بخون", "صفحه را بخوان", "بخونش") -> screen { answer(it.read().ifBlank { "چیزی برای خواندن نیست" }) }
            has("لایک", "پسند") -> screen { s ->
                if (!s.tap("لایک", "like", "پسندیدن", "پسند", "لایک")) answer("دکمه لایک پیدا نشد")
            }
            !has("زنگ") && (has("بزن روی", "کلیک کن") ||
                word("بزن") && word("روی", "رو", "را")) -> screen { s ->
                val drop = setOf("بزن", "روی", "رو", "را", "کلیک", "کن", "دکمه", "گزینه", "اون", "آن", "حالا", "خب")
                val name = tokens.filter { it !in drop }.joinToString(" ")
                if (name.isBlank()) answer("بگو روی چی بزنم")
                else s.find(name) { answer("$name را پیدا نکردم. بگو شماره‌ها") }
            }
            has("قطع کن", "قطعش کن", "تماس رو قطع") -> hangUp()
            has("تماس بگیر", "زنگ بزن", "تماس بگیرید", "زنگ بزنید") -> call(t)
            has("تماسگیر", "تماس گیر", "شماره گیر") -> launch(Intent(Intent.ACTION_DIAL), "تلفن")
            has("بخش تماس", "تلفن رو باز", "تماس رو باز") -> launch(Intent(Intent.ACTION_DIAL), "تلفن")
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
            has("سلام") && tokens.size <= 3 -> answer("سلام داداش، در خدمتم")
            has("چند تا برنامه", "چند برنامه", "تعداد برنامه", "تعداد اپ", "چند تا اپ") ->
                answer("${installedApps().size} برنامه روی گوشی داری")
            has("لیست برنامه", "برنامه هامو بگو", "اسم برنامه") ->
                answer(installedApps().take(25).joinToString("، ") { it.second })
            has("فیلتر", "وی پی ان") -> openByName("فیلتر")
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
            has("ببند") -> screen {
                it.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                answer("بستم")
            }
            has("سایت") && open -> {
                val name = tokens.filter { it !in filler && it !in setOf("سایت", "این", "یک") }.joinToString(" ")
                val url = "https://www.google.com/search?q=" + Uri.encode(name)
                launch(Intent(Intent.ACTION_VIEW, Uri.parse(if (name.isBlank()) "https://www.google.com" else url)), "مرورگر")
            }
            has("جستجو کن", "سرچ کن") -> {
                val query = t.replace("جستجو کن", "").replace("سرچ کن", "").trim()
                val url = "https://www.google.com/search?q=" + Uri.encode(query)
                launch(Intent(Intent.ACTION_VIEW, Uri.parse(url)), "جستجو")
            }
            open -> openByName(t)
            else -> {
                val app = if (tokens.size <= 4) namedApp(t, tokens) else null
                if (app != null) openByName(app) else think(raw)
            }
        }
    }

    private val telegram = TelegramTask { answer(it) }

    private val agent = Agent(this, { answer(it) }, { installedApps() })

    private fun telegramApp(): String? {
        val apps = installedApps()
        return (apps.firstOrNull { it.first == "org.telegram.messenger" }
            ?: apps.firstOrNull { it.first.startsWith("org.telegram") }
            ?: apps.firstOrNull { it.second == "telegram" || it.second == "تلگرام" })?.first
    }

    /** "سه", "بزن بیست و یک" or "۵" as a number; null when the words are something else. */
    private fun spokenNumber(tokens: List<String>): Int? {
        val skip = setOf("بزن", "روی", "رو", "را", "شماره", "عدد", "و", "کلیک", "کن")
        val rest = tokens.filter { it.isNotBlank() && it !in skip }
        if (rest.isEmpty()) return null
        var sum = 0
        for (word in rest) {
            val digits = word.map { if (it in '۰'..'۹') '0' + (it - '۰') else it }.joinToString("")
            sum += digits.toIntOrNull() ?: when (word) {
                "یک", "یه" -> 1
                "دو" -> 2
                "سه" -> 3
                "چهار", "چار" -> 4
                "پنج" -> 5
                "شش", "شیش" -> 6
                "هفت" -> 7
                "هشت" -> 8
                "نه" -> 9
                "ده" -> 10
                "یازده" -> 11
                "دوازده" -> 12
                "سیزده" -> 13
                "چهارده" -> 14
                "پانزده", "پونزده" -> 15
                "شانزده", "شونزده" -> 16
                "هفده", "هیفده" -> 17
                "هجده", "هیجده" -> 18
                "نوزده" -> 19
                "بیست" -> 20
                "سی" -> 30
                "چهل" -> 40
                else -> return null
            }
        }
        return sum
    }

    private fun screen(action: (ScreenService) -> Unit) {
        val service = ScreenService.instance
        if (service == null) answer("اول کنترل صفحه را از داخل برنامه روشن کن") else action(service)
    }

    // words people say for an app, and pieces of its package name or label
    private val aliases = listOf(
        listOf("گالری", "عکس ها") to listOf("gallery", "گالری", "photos"),
        listOf("تلگرام") to listOf("org.telegram", "challegram", "telegram", "تلگرام"),
        listOf("روبیکا", "روبی کا") to listOf("rbmain", "resaneh1", "rubika", "روبیکا"),
        listOf("ایتا", "ایما") to listOf("eitaa", "ایتا"),
        listOf("اینستا") to listOf("instagram", "اینستاگرام"),
        listOf("واتس", "واتساپ") to listOf("whatsapp", "واتساپ"),
        listOf("یوتیوب") to listOf("youtube", "یوتیوب"),
        listOf("کروم", "مرورگر", "گوگل") to listOf("chrome", "browser", "مرورگر"),
        listOf("مخاطب") to listOf("contacts", "مخاطب"),
        listOf("پیامک", "پیام ها") to listOf("mms", "messaging", "پیام"),
        listOf("ماشین حساب") to listOf("calculator", "ماشین حساب"),
        listOf("آهنگ", "موزیک") to listOf("music", "موسیقی"),
        listOf("فایل") to listOf("fileexplorer", "filemanager", "documentsui", "فایل"),
        listOf("بازار") to listOf("farsitel", "بازار"),
        listOf("فیلتر") to listOf("v2ray", "vpn", "hiddify", "psiphon", "فیلتر"),
        listOf("نقشه", "نشان") to listOf("neshan", "balad", "maps", "نشان", "بلد")
    )

    private val filler = setOf(
        "باز", "واز", "وا", "کن", "رو", "را", "ما", "مو", "من", "برنامه", "اپ", "برام", "واسم",
        "برای", "روشن", "برو", "تو", "توی", "داخل", "بخش", "لطفا", "و", "سریع", "خیلی", "حالا",
        "الان", "همین", "همون", "دیگه", "آقا", "داداش", "یه"
    )

    private fun distance(a: String, b: String): Int {
        var row = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val next = IntArray(b.length + 1)
            next[0] = i
            for (j in 1..b.length) {
                val change = row[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1
                next[j] = minOf(change, row[j] + 1, next[j - 1] + 1)
            }
            row = next
        }
        return row[b.length]
    }

    /** The apps installed right now as (package, name), so new apps are found too. */
    private fun installedApps(): List<Pair<String, String>> {
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return packageManager.queryIntentActivities(launcher, 0)
            .filter { it.activityInfo.packageName != packageName }
            .map { it.activityInfo.packageName to ScreenService.clean(it.loadLabel(packageManager).toString()) }
            .distinctBy { it.first }
    }

    private fun namedApp(t: String, tokens: List<String>): String? {
        aliases.firstOrNull { entry -> entry.first.any { t.contains(it) } }?.let { return it.first.first() }
        return installedApps().firstOrNull { it.second.length > 3 && it.second in tokens }?.second
    }

    private fun openByName(t: String) {
        val apps = installedApps()
        var rest = " $t "
        val alias = aliases.firstOrNull { entry -> entry.first.any { t.contains(it) } }
        val words = t.split(" ").filter { it.isNotBlank() && it !in filler }
        val name = words.joinToString("")
        // an app whose label is exactly what was said wins over the word list
        val exact = apps.firstOrNull { name.length > 1 && it.second.replace(" ", "") == name }
        var found = exact ?: if (alias != null) {
            alias.second.firstNotNullOfOrNull { hint ->
                apps.firstOrNull { it.first.lowercase().contains(hint) || it.second.contains(hint) }
            }
        } else null
        if (exact != null) {
            rest = ""
        } else if (found != null) {
            alias?.first?.forEach { rest = rest.replace(Regex("$it\\S*"), " ") }
        } else if (name.length > 1) {
            found = apps.firstOrNull { it.second.replace(" ", "") == name }
                ?: apps.firstOrNull { it.second.replace(" ", "").let { l -> l.length > 2 && (l.contains(name) || name.contains(l)) } }
                ?: apps.firstOrNull { name.length > 3 && distance(it.second.replace(" ", ""), name) <= 1 }
            // Persian speech against an English label, only when one app fits
            val sound = AppNames.sound(name)
            if (found == null && sound.length >= 3) {
                found = apps.filter { AppNames.sound(it.second) == sound }.singleOrNull()
            }
            rest = ""
        }
        val extra = rest.split(" ").filter { it.isNotBlank() && it !in filler }.joinToString(" ")
        val app = found
        if (app != null) {
            val intent = packageManager.getLaunchIntentForPackage(app.first) ?: return answer("باز نشد")
            launch(intent, app.second)
            // "open this person in telegram": press the name once the app is up
            if (extra.length > 1) Handler(Looper.getMainLooper()).postDelayed({
                ScreenService.instance?.tap(extra, extra)
            }, 3500)
        } else if (name.isNotBlank() && ScreenService.instance?.tap(words.joinToString(" "), words.joinToString(" ")) == true) {
            answer("باز کردم")
        } else {
            if (Brain.enoughRam(this) && Brain.ready(this)) think(t)
            else answer("${words.joinToString(" ")} را پیدا نکردم")
        }
    }

    private fun call(t: String) {
        if (checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED ||
            checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED
        ) return answer("اول برنامه را باز کن و اجازه‌ی تماس و مخاطبین را بده")
        val skip = setOf(
            "با", "به", "تماس", "بگیر", "بگیرید", "زنگ", "بزن", "بزنید", "برام", "واسم", "تلفن", "رو", "را",
            "لطفا", "یه", "من", "آقا", "الان", "حالا", "سریع", "داداش"
        )
        val said = t.split(" ").filter { it.isNotBlank() && it !in skip }.joinToString(" ")
        if (said.isBlank()) return launch(Intent(Intent.ACTION_DIAL), "تلفن")
        val contacts = ArrayList<Pair<String, String>>()
        contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(
                ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                ContactsContract.CommonDataKinds.Phone.NUMBER
            ), null, null, null
        )?.use { c ->
            while (c.moveToNext()) contacts.add((c.getString(0) ?: "") to (c.getString(1) ?: ""))
        }
        // "مامانم" also finds "مامان"
        val tries = listOf(said, said.removeSuffix("م"), said.removeSuffix("ام")).filter { it.length > 1 }.distinct()
        for (name in tries) {
            val exact = contacts.filter { ScreenService.clean(it.first) == name }
            val matches = exact.ifEmpty { contacts.filter { ScreenService.clean(it.first).contains(name) } }
            val names = matches.map { it.first }.distinct()
            if (names.size > 1) return answer("چند مخاطب هست: ${names.take(4).joinToString("، ")}. اسم کامل را بگو")
            if (names.size == 1) {
                val uri = Uri.fromParts("tel", matches.first().second, null)
                return launch(Intent(Intent.ACTION_CALL, uri), "تماس با ${names.first()}")
            }
        }
        answer("مخاطبی به اسم $said پیدا نکردم")
    }

    // everything stays on the phone: the brain is a model file on the phone itself
    private fun unknown() {
        if (appVisible) return answer("متوجه نشدم")
        said = "متوجه نشدم"
        changed()
    }

    private fun think(words: String) {
        if (words.split(" ").size < 2 || !Brain.enoughRam(this) || !Brain.ready(this)) return unknown()
        if (Brain.busy) return
        said = "دارم فکر می‌کنم…"
        changed()
        val apps = installedApps()
        val system = "تو مغز دستیار صوتی Baby AI روی گوشی اندروید هستی. " +
            "جمله‌ی کاربر از تشخیص صدا آمده و ممکن است کلمه‌هایش اشتباه باشد؛ منظورش را حدس بزن. " +
            "فقط یک خط بنویس، دقیقا به یکی از این شکل‌ها:\n" +
            "کار: (اگر باید داخل یک برنامه کاری انجام شود)\n" +
            "باز: نام برنامه از فهرست\nخانه\nبرگشت\nپایین\nبالا\nبگو: یک جواب کوتاه فارسی\n" +
            "اگر مطمئن نیستی، با «بگو:» بپرس منظورش چیست.\n" +
            "فهرست برنامه‌ها: " + apps.joinToString("، ") { it.second }
        Brain.ask(this, system, words) { reply, problem ->
            if (destroyed || !on) return@ask
            if (reply == null) return@ask answer("مغز اجرا نشد: $problem")
            val line = reply.lineSequence().firstOrNull { it.isNotBlank() }?.trim() ?: ""
            if (line.startsWith("کار")) agent.start(words) else obey(line, apps)
        }
    }

    // only harmless actions: the brain never calls or sends anything by itself
    private fun obey(line: String, apps: List<Pair<String, String>>) {
        val word = ScreenService.clean(line).trim('.', '«', '»', ' ')
        when {
            word.startsWith("باز:") -> {
                val name = word.removePrefix("باز:").trim('.', '«', '»', ' ')
                val app = apps.firstOrNull { it.second == name }
                    ?: apps.firstOrNull { name.length > 2 && it.second.contains(name) }
                val intent = app?.let { packageManager.getLaunchIntentForPackage(it.first) }
                if (app != null && intent != null) launch(intent, app.second) else answer("$name را پیدا نکردم")
            }
            word == "خانه" -> screen { it.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME) }
            word == "برگشت" -> screen { it.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK) }
            word == "پایین" -> screen { it.scroll(true) }
            word == "بالا" -> screen { it.scroll(false) }
            else -> answer(line.removePrefix("بگو:").trim().ifBlank { "متوجه نشدم" })
        }
    }

    private fun opinion(question: String) = screen { s ->
        val seen = s.read()
        when {
            !Brain.enoughRam(this) -> answer("رم این گوشی برای مغز کافی نیست")
            !Brain.ready(this) -> answer("اول مغز را از داخل برنامه دانلود کن")
            seen.isBlank() -> answer("نوشته‌ای روی صفحه نمی‌بینم")
            !Brain.busy -> {
                said = "دارم فکر می‌کنم…"
                changed()
                val system = "نوشته‌های روی صفحه‌ی گوشی کاربر این است: " + seen +
                    "\nبه سؤالش کوتاه و ساده به فارسی جواب بده و نظرت را بگو."
                Brain.ask(this, system, question) { reply, problem ->
                    if (!destroyed && on) answer(reply ?: "مغز اجرا نشد: $problem")
                }
            }
        }
    }

    private fun launch(intent: Intent, name: String) {
        val screen = ScreenService.instance
        // Android silently blocks opening apps from the background without one of these
        if (screen == null && !appVisible && !Settings.canDrawOverlays(this)) {
            return answer("برای باز کردن، کنترل صفحه را از داخل برنامه روشن کن")
        }
        val metrics = resources.displayMetrics
        screen?.show("$name", metrics.widthPixels * 0.6f, metrics.heightPixels * 0.4f)
        Handler(Looper.getMainLooper()).postDelayed({
            try {
                (screen ?: this).startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) {
                answer("$name باز نشد")
            }
        }, if (screen == null) 0L else 200L)
        said = "$name را باز می‌کنم"
        // a short ready-made word, so opening an app is never held back by the voice
        speak("باشه")
        changed()
    }

    override fun onDestroy() {
        ScreenService.instance?.stay(false)
        destroyed = true
        telegram.cancel()
        agent.cancel()
        unregisterReceiver(installs)
        quickInstall.removeCallbacksAndMessages(null)
        on = false
        updateTab()
        stopListening()
        quick.removeCallbacksAndMessages(null)
        voice?.close()
        model?.close()
        instance = null
        changed()
        super.onDestroy()
    }
}
