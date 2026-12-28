package com.moj.assistant

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCharacteristics
import android.os.BatteryManager
import android.os.Bundle
import android.provider.AlarmClock
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import java.io.File
import java.util.Calendar
import java.util.Locale
import kotlin.concurrent.thread

class MainActivity : Activity(), RecognitionListener {
    private lateinit var camera: CameraPreview
    private lateinit var water: WaterView
    private lateinit var status: TextView
    private lateinit var you: TextView
    private lateinit var reply: TextView
    private lateinit var power: Button
    private lateinit var sound: Button
    private lateinit var eye: Button

    private var model: Model? = null
    private var service: SpeechService? = null
    private var recognizer: Recognizer? = null
    private var tts: TextToSpeech? = null
    private var canSpeak = false
    private var on = true
    private var muted = false
    private var cameraMode = 0
    private var visibleNow = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        build()
        setupVoice()
        loadModel()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun round(colors: IntArray, radius: Int) = GradientDrawable(GradientDrawable.Orientation.TL_BR, colors).apply {
        cornerRadius = dp(radius).toFloat()
        setStroke(dp(1), Color.parseColor("#73B4D2FF"))
    }

    private fun solid(color: String, radius: Int) =
        round(intArrayOf(Color.parseColor(color), Color.parseColor(color)), radius)

    private fun text(size: Float, color: Int = Color.WHITE) = TextView(this).apply {
        textSize = size
        setTextColor(color)
        gravity = Gravity.CENTER
    }

    private fun build() {
        val root = FrameLayout(this)
        root.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.parseColor("#1A2560"), Color.parseColor("#05060F"))
        )
        camera = CameraPreview(this)
        camera.visibility = View.INVISIBLE
        root.addView(camera)
        val shade = View(this)
        shade.setBackgroundColor(Color.parseColor("#40050614"))
        root.addView(shade)

        val column = LinearLayout(this)
        column.orientation = LinearLayout.VERTICAL
        column.gravity = Gravity.CENTER_HORIZONTAL
        column.layoutDirection = View.LAYOUT_DIRECTION_RTL
        column.setPadding(dp(22), dp(16), dp(22), dp(16))
        column.fitsSystemWindows = true

        val title = text(26f)
        title.text = "\u0645\u0648\u062c"
        column.addView(title)

        water = WaterView(this)
        water.setLayerType(View.LAYER_TYPE_SOFTWARE, null)
        column.addView(water, LinearLayout.LayoutParams(-1, 0, 1f))

        status = text(18f, Color.parseColor("#9FE8FF"))
        column.addView(status)

        you = text(15f)
        reply = text(15f)
        you.background = solid("#CC3550C8", 18)
        reply.background = solid("#B3141A38", 18)
        for (bubble in listOf(you, reply)) {
            bubble.setPadding(dp(16), dp(10), dp(16), dp(10))
            bubble.visibility = View.INVISIBLE
            val params = LinearLayout.LayoutParams(-2, -2)
            params.topMargin = dp(10)
            column.addView(bubble, params)
        }

        val panel = LinearLayout(this)
        panel.gravity = Gravity.CENTER
        panel.background = solid("#99101634", 34)
        panel.setPadding(dp(14), dp(10), dp(14), dp(10))

        sound = button(12f) {
            muted = !muted
            if (muted) tts?.stop()
            if (muted) pause(false)
            refresh()
        }
        power = button(16f) {
            on = !on
            if (on) listen() else stopListening()
            refresh()
        }
        eye = button(12f) { nextCamera() }
        panel.addView(sound, LinearLayout.LayoutParams(dp(76), dp(60)))
        val middle = LinearLayout.LayoutParams(dp(84), dp(84))
        middle.marginStart = dp(12)
        middle.marginEnd = dp(12)
        panel.addView(power, middle)
        panel.addView(eye, LinearLayout.LayoutParams(dp(76), dp(60)))

        val params = LinearLayout.LayoutParams(-2, -2)
        params.topMargin = dp(16)
        column.addView(panel, params)
        root.addView(column)
        setContentView(root)
        status.text = "\u062f\u0631 \u062d\u0627\u0644 \u0622\u0645\u0627\u062f\u0647\u200c\u0634\u062f\u0646\u2026"
        refresh()
    }

    private fun button(size: Float, action: () -> Unit) = Button(this).apply {
        textSize = size
        setTextColor(Color.WHITE)
        isAllCaps = false
        setPadding(0, 0, 0, 0)
        stateListAnimator = null
        setOnClickListener { action() }
    }

    private fun refresh() {
        power.text = if (on) "\u23fb\n\u0642\u0637\u0639" else "\u23fb\n\u0648\u0635\u0644"
        power.background = if (on) round(intArrayOf(Color.parseColor("#FF7A8A"), Color.parseColor("#D61F55")), 36)
        else round(intArrayOf(Color.parseColor("#22B98A"), Color.parseColor("#0B6B62")), 36)
        sound.text = if (muted) "\u0635\u062f\u0627\n\u0628\u0633\u062a\u0647" else "\u0635\u062f\u0627\n\u0628\u0627\u0632"
        sound.background = solid(if (muted) "#8A2F45" else "#1B2A5E", 22)
        eye.text = when (cameraMode) {
            1 -> "\u062f\u0648\u0631\u0628\u06cc\u0646\n\u0639\u0642\u0628"
            2 -> "\u062f\u0648\u0631\u0628\u06cc\u0646\n\u062c\u0644\u0648"
            else -> "\u062f\u0648\u0631\u0628\u06cc\u0646\n\u062e\u0627\u0645\u0648\u0634"
        }
        eye.background = solid(if (cameraMode == 0) "#1B2A5E" else "#0D6E78", 22)
        water.active = on && service != null
        if (model != null) {
            status.text = if (on) "\u062f\u0627\u0631\u0645 \u06af\u0648\u0634 \u0645\u06cc\u200c\u062f\u0645\u2026" else "\u0645\u0648\u062c \u062e\u0627\u0645\u0648\u0634 \u0627\u0633\u062a"
        }
    }

    // ---------- camera ----------

    private fun nextCamera() = setCamera((cameraMode + 1) % 3)

    private fun setCamera(mode: Int) {
        if (mode != 0 && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
            cameraMode = mode
            requestPermissions(arrayOf(Manifest.permission.CAMERA), 2)
            return
        }
        cameraMode = mode
        camera.show(facing())
        refresh()
    }

    private fun facing(): Int? = when (cameraMode) {
        1 -> CameraCharacteristics.LENS_FACING_BACK
        2 -> CameraCharacteristics.LENS_FACING_FRONT
        else -> null
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        val granted = grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED
        if (requestCode == 1 && granted) listen()
        if (requestCode == 2) {
            if (!granted) cameraMode = 0
            camera.show(facing())
        }
        refresh()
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
                runOnUiThread {
                    model = loaded
                    listen()
                    refresh()
                }
            } catch (e: Exception) {
                runOnUiThread { status.text = "\u0645\u062f\u0644 \u0635\u062f\u0627 \u0628\u0627\u0631\u06af\u0630\u0627\u0631\u06cc \u0646\u0634\u062f" }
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
        if (!on || !visibleNow || service != null) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return
        try {
            recognizer = Recognizer(loaded, 16000f)
            service = SpeechService(recognizer, 16000f).also { it.startListening(this) }
        } catch (e: Exception) {
            status.text = "\u0645\u06cc\u06a9\u0631\u0648\u0641\u0648\u0646 \u0628\u0627\u0632 \u0646\u0634\u062f"
        }
        water.active = on && service != null
    }

    private fun stopListening() {
        service?.stop()
        service?.shutdown()
        service = null
        recognizer?.close()
        recognizer = null
    }

    private fun pause(value: Boolean) {
        service?.setPause(value)
    }

    override fun onPartialResult(hypothesis: String?) {
        val words = JSONObject(hypothesis ?: return).optString("partial")
        if (words.isNotBlank()) {
            you.text = words
            you.visibility = View.VISIBLE
        }
    }

    override fun onResult(hypothesis: String?) {
        val words = JSONObject(hypothesis ?: return).optString("text")
        if (words.isBlank()) return
        you.text = words
        you.visibility = View.VISIBLE
        handle(words)
    }

    override fun onFinalResult(hypothesis: String?) {}
    override fun onError(exception: Exception?) {
        stopListening()
        status.text = "\u062e\u0637\u0627\u06cc \u0645\u06cc\u06a9\u0631\u0648\u0641\u0648\u0646"
    }

    override fun onTimeout() {}

    private fun setupVoice() {
        tts = TextToSpeech(this) { code ->
            if (code == TextToSpeech.SUCCESS) {
                val result = tts?.setLanguage(Locale("fa", "IR")) ?: TextToSpeech.LANG_NOT_SUPPORTED
                canSpeak = result >= TextToSpeech.LANG_AVAILABLE
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(id: String?) {}
                    override fun onDone(id: String?) = runOnUiThread { pause(false) }
                    @Deprecated("Deprecated in Java")
                    override fun onError(id: String?) = runOnUiThread { pause(false) }
                })
            }
        }
    }

    private fun answer(words: String) {
        reply.text = words
        reply.visibility = View.VISIBLE
        if (canSpeak && !muted) {
            // do not listen to our own voice
            pause(true)
            tts?.speak(words, TextToSpeech.QUEUE_FLUSH, null, "answer")
        }
    }

    // ---------- commands ----------

    private fun handle(raw: String) {
        val t = raw.replace('\u064a', '\u06cc').replace('\u0643', '\u06a9').replace('\u200c', ' ')
        fun has(vararg words: String) = words.any { t.contains(it) }
        val open = has("\u0628\u0627\u0632", "\u0631\u0648\u0634\u0646", "\u0628\u0631\u0648")
        val close = has("\u0628\u0628\u0646\u062f", "\u062e\u0627\u0645\u0648\u0634", "\u0642\u0637\u0639")

        when {
            has("\u062f\u0648\u0631\u0628\u06cc\u0646") && close -> {
                setCamera(0)
                answer("\u062f\u0648\u0631\u0628\u06cc\u0646 \u0628\u0633\u062a\u0647 \u0634\u062f")
            }
            has("\u062c\u0644\u0648", "\u0633\u0644\u0641\u06cc") -> {
                setCamera(2)
                answer("\u062f\u0648\u0631\u0628\u06cc\u0646 \u062c\u0644\u0648")
            }
            has("\u062f\u0648\u0631\u0628\u06cc\u0646", "\u0639\u0642\u0628") -> {
                setCamera(1)
                answer("\u062f\u0648\u0631\u0628\u06cc\u0646 \u0639\u0642\u0628")
            }
            has("\u0628\u0627\u062a\u0631\u06cc", "\u0634\u0627\u0631\u0698") -> {
                val manager = getSystemService(BATTERY_SERVICE) as BatteryManager
                val percent = manager.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
                answer("\u0628\u0627\u062a\u0631\u06cc $percent \u062f\u0631\u0635\u062f \u0627\u0633\u062a")
            }
            has("\u0633\u0627\u0639\u062a") && open -> launch(Intent(AlarmClock.ACTION_SHOW_ALARMS), "\u0633\u0627\u0639\u062a")
            has("\u0633\u0627\u0639\u062a") -> {
                val now = Calendar.getInstance()
                val minute = now.get(Calendar.MINUTE).toString().padStart(2, '0')
                answer("\u0633\u0627\u0639\u062a ${now.get(Calendar.HOUR_OF_DAY)}:$minute \u0627\u0633\u062a")
            }
            has("\u062a\u0646\u0638\u06cc\u0645\u0627\u062a") -> launch(Intent(Settings.ACTION_SETTINGS), "\u062a\u0646\u0638\u06cc\u0645\u0627\u062a")
            has("\u062a\u0644\u06af\u0631\u0627\u0645") -> app("org.telegram.messenger", "\u062a\u0644\u06af\u0631\u0627\u0645")
            has("\u0627\u06cc\u0646\u0633\u062a\u0627") -> app("com.instagram.android", "\u0627\u06cc\u0646\u0633\u062a\u0627\u06af\u0631\u0627\u0645")
            has("\u0648\u0627\u062a\u0633") -> app("com.whatsapp", "\u0648\u0627\u062a\u0633\u0627\u067e")
            has("\u06a9\u0631\u0648\u0645", "\u0645\u0631\u0648\u0631\u06af\u0631") -> app("com.android.chrome", "\u0645\u0631\u0648\u0631\u06af\u0631")
            has("\u0633\u0644\u0627\u0645") -> answer("\u0633\u0644\u0627\u0645 \u062f\u0627\u062f\u0627\u0634")
            else -> answer("\u0627\u06cc\u0646 \u062f\u0633\u062a\u0648\u0631 \u0631\u0627 \u0647\u0646\u0648\u0632 \u0628\u0644\u062f \u0646\u06cc\u0633\u062a\u0645")
        }
    }

    private fun app(packageName: String, name: String) {
        val intent = packageManager.getLaunchIntentForPackage(packageName)
        if (intent == null) answer("$name \u0646\u0635\u0628 \u0646\u06cc\u0633\u062a") else launch(intent, name)
    }

    private fun launch(intent: Intent, name: String) {
        try {
            answer("$name \u0631\u0627 \u0628\u0627\u0632 \u0645\u06cc\u200c\u06a9\u0646\u0645")
            startActivity(intent)
        } catch (e: Exception) {
            answer("$name \u0628\u0627\u0632 \u0646\u0634\u062f")
        }
    }

    // ---------- lifecycle: mic and camera work only while the screen is open ----------

    override fun onResume() {
        super.onResume()
        visibleNow = true
        listen()
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) camera.show(facing())
        refresh()
    }

    override fun onPause() {
        visibleNow = false
        stopListening()
        camera.close()
        super.onPause()
    }

    override fun onDestroy() {
        tts?.shutdown()
        model?.close()
        super.onDestroy()
    }
}
