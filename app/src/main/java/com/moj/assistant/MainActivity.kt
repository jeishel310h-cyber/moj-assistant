package com.moj.assistant

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.net.Uri
import android.os.Build
import android.text.InputType
import android.widget.EditText
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.hardware.camera2.CameraCharacteristics
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

class MainActivity : Activity() {
    private lateinit var camera: CameraPreview
    private lateinit var water: WaterView
    private lateinit var status: TextView
    private lateinit var you: TextView
    private lateinit var reply: TextView
    private lateinit var power: ImageButton
    private lateinit var sound: ImageButton
    private lateinit var eye: ImageButton

    private var cameraMode = 0
    private var askedOverlay = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        watchCrashes()
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        build()
        val needed = mutableListOf<String>()
        if (!hasMic()) needed.add(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) needed.add(Manifest.permission.POST_NOTIFICATIONS)
        for (permission in listOf(
            Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE, Manifest.permission.ANSWER_PHONE_CALLS
        )) {
            if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) needed.add(permission)
        }
        if (needed.isNotEmpty()) requestPermissions(needed.toTypedArray(), 1)
        readIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        readIntent(intent)
    }

    private fun readIntent(intent: Intent) {
        val mode = intent.getIntExtra(AssistantService.CAMERA_MODE, -1)
        if (mode >= 0) {
            intent.removeExtra(AssistantService.CAMERA_MODE)
            setCamera(mode)
        }
    }

    // if the app ever crashes, show why on the next start so it can be sent as a screenshot
    private fun watchCrashes() {
        val prefs = applicationContext.getSharedPreferences("crash", MODE_PRIVATE)
        prefs.getString("last", null)?.let {
            prefs.edit().remove("last").apply()
            AlertDialog.Builder(this).setTitle("خطای دفعه‌ی قبل (عکس بگیر و بفرست)")
                .setMessage(it).setPositiveButton("باشه", null).show()
        }
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            prefs.edit().putString("last", error.stackTraceToString().take(1200)).commit()
            previous?.uncaughtException(thread, error)
        }
    }

    private fun hasMic() = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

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
            intArrayOf(Color.parseColor("#3D52B8"), Color.parseColor("#151C48"))
        )
        camera = CameraPreview(this)
        camera.visibility = View.INVISIBLE
        root.addView(camera)
        val shade = View(this)
        shade.setBackgroundColor(Color.parseColor("#18101840"))
        root.addView(shade)

        val column = LinearLayout(this)
        column.orientation = LinearLayout.VERTICAL
        column.gravity = Gravity.CENTER_HORIZONTAL
        column.layoutDirection = View.LAYOUT_DIRECTION_RTL
        column.setPadding(dp(22), dp(16), dp(22), dp(16))
        column.fitsSystemWindows = true

        val chips = LinearLayout(this)
        chips.gravity = Gravity.CENTER
        fun chip(label: String, action: () -> Unit) {
            val view = button(12f, action)
            view.text = label
            view.background = solid("#B33A54C8", 18)
            val params = LinearLayout.LayoutParams(dp(140), dp(38))
            params.marginStart = dp(6)
            params.marginEnd = dp(6)
            chips.addView(view, params)
        }
        chip("کنترل صفحه") { screenDialog() }
        chip("کلید هوش مصنوعی") { keyDialog() }
        column.addView(chips)
        val version = text(13f, Color.parseColor("#9FE8FF"))
        version.text = "Baby AI 0.8"
        column.addView(version)

        water = WaterView(this)
        column.addView(water, LinearLayout.LayoutParams(-1, 0, 1f))

        status = text(18f, Color.parseColor("#9FE8FF"))
        column.addView(status)

        you = text(15f)
        reply = text(15f)
        you.background = solid("#E64F70F0", 18)
        reply.background = solid("#D9323E78", 18)
        for (bubble in listOf(you, reply)) {
            bubble.setPadding(dp(20), dp(12), dp(20), dp(12))
            bubble.visibility = View.INVISIBLE
            val params = LinearLayout.LayoutParams(-2, -2)
            params.topMargin = dp(10)
            // one bubble on each side
            params.gravity = if (bubble === you) Gravity.START else Gravity.END
            column.addView(bubble, params)
        }

        val panel = LinearLayout(this)
        panel.gravity = Gravity.CENTER
        panel.background = solid("#B32A3770", 34)
        panel.setPadding(dp(14), dp(10), dp(14), dp(10))

        sound = roundButton(R.drawable.ic_speaker) { AssistantService.instance?.toggleMute() }
        power = roundButton(R.drawable.ic_power) {
            val service = AssistantService.instance
            if (service != null) service.toggleOn() else startAssistant()
        }
        eye = roundButton(R.drawable.ic_camera) { nextCamera() }
        panel.layoutDirection = View.LAYOUT_DIRECTION_LTR
        panel.addView(sound, LinearLayout.LayoutParams(dp(60), dp(60)))
        val middle = LinearLayout.LayoutParams(dp(82), dp(82))
        middle.marginStart = dp(34)
        middle.marginEnd = dp(34)
        panel.addView(power, middle)
        panel.addView(eye, LinearLayout.LayoutParams(dp(60), dp(60)))

        val params = LinearLayout.LayoutParams(-2, -2)
        params.topMargin = dp(16)
        column.addView(panel, params)
        root.addView(column)
        setContentView(root)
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

    private fun roundButton(icon: Int, action: () -> Unit) = ImageButton(this).apply {
        setImageResource(icon)
        scaleType = ImageView.ScaleType.FIT_CENTER
        stateListAnimator = null
        setOnClickListener { action() }
    }

    private fun circle(from: String, to: String, ring: String, width: Int) =
        GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(Color.parseColor(from), Color.parseColor(to))).apply {
            shape = GradientDrawable.OVAL
            setStroke(dp(width), Color.parseColor(ring))
        }

    private fun refresh() {
        val service = AssistantService.instance
        val on = service?.on ?: false
        val muted = service?.muted ?: false
        power.background = if (on) circle("#FF6478", "#E01848", "#80FF8CA0", 5)
        else circle("#2FD6A0", "#0B7A6A", "#8070FFD0", 5)
        power.setPadding(dp(22), dp(22), dp(22), dp(22))
        sound.background = if (muted) circle("#A8405A", "#6E2038", "#66FFFFFF", 1) else circle("#4C66D0", "#2C3C92", "#99C8DCFF", 1)
        sound.setPadding(dp(17), dp(17), dp(17), dp(17))
        status.text = service?.status ?: if (hasMic()) "Baby AI خاموش است" else "اجازه‌ی میکروفون را بده"
        show(you, service?.heard ?: "")
        show(reply, service?.said ?: "")
        water.active = service?.listening ?: false
        eye.background = if (cameraMode == 0) circle("#4C66D0", "#2C3C92", "#99C8DCFF", 1)
        else circle("#12A0AC", "#0A6470", "#AA8CF4FF", 2)
        eye.setPadding(dp(17), dp(17), dp(17), dp(17))
    }

    private fun show(bubble: TextView, words: String) {
        bubble.text = words
        bubble.visibility = if (words.isBlank()) View.INVISIBLE else View.VISIBLE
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
        if (requestCode == 1 && hasMic()) {
            startAssistant()
            askOverlay()
        }
        if (requestCode == 2) {
            if (grantResults.firstOrNull() != PackageManager.PERMISSION_GRANTED) cameraMode = 0
            camera.show(facing())
        }
        refresh()
    }

    // ---------- assistant service and permissions ----------

    private fun startAssistant() {
        if (!hasMic()) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
            return
        }
        startForegroundService(Intent(this, AssistantService::class.java))
    }

    private fun askOverlay() {
        if (askedOverlay || !hasMic() || Settings.canDrawOverlays(this)) return
        askedOverlay = true
        AlertDialog.Builder(this)
            .setMessage("برای اینکه دکمه‌ی کناری بیرون از برنامه بماند، در صفحه‌ی بعد Baby AI را روشن کن.")
            .setPositiveButton("برو") { _, _ ->
                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
            }
            .setNegativeButton("بعداً", null)
            .show()
    }

    private fun keyDialog() {
        val input = EditText(this)
        input.hint = "sk-or-..."
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
        input.setText(AiClient.key(this))
        AlertDialog.Builder(this)
            .setTitle("کلید OpenRouter")
            .setView(input)
            .setPositiveButton("ذخیره") { _, _ -> AiClient.save(this, input.text.toString()) }
            .setNegativeButton("لغو", null)
            .show()
    }

    private fun screenDialog() {
        if (ScreenService.instance != null) {
            AlertDialog.Builder(this).setMessage("کنترل صفحه روشن است.").setPositiveButton("باشه", null).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("کنترل صفحه")
            .setMessage("در صفحه‌ی بعد: برنامه‌های دانلودشده، بعد Baby AI، بعد روشن.\n\nاگر خاکستری بود: تنظیمات برنامه‌ی Baby AI، سه نقطه، اجازه‌ی تنظیمات محدودشده.")
            .setPositiveButton("برو") { _, _ -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            .setNegativeButton("لغو", null)
            .show()
    }

    // ---------- lifecycle: the camera works only while this screen is open ----------

    override fun onStart() {
        super.onStart()
        AssistantService.appVisible = true
        AssistantService.onChange = { refresh() }
        AssistantService.instance?.updateTab()
    }

    override fun onResume() {
        super.onResume()
        if (AssistantService.instance == null && hasMic()) startAssistant()
        askOverlay()
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) camera.show(facing())
        // the service is created a moment after it is started
        water.post { refresh() }
        refresh()
    }

    override fun onPause() {
        camera.close()
        super.onPause()
    }

    override fun onStop() {
        AssistantService.appVisible = false
        AssistantService.onChange = null
        AssistantService.instance?.updateTab()
        super.onStop()
    }
}
