package com.moj.assistant

import android.app.ActivityManager
import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import java.io.File
import java.util.concurrent.Executors

/**
 * The offline brain: a language model that runs on the phone itself.
 * The internet is used once, to download the model file.
 */
object Brain {
    /** The light brain fits phones with 6 GB of memory or more, the strong one 8 GB or more. */
    enum class Kind(val title: String, val file: String, val smallest: Long, val size: String, val url: String, val mirror: String) {
        LIGHT(
            "Mini", "brain.litertlm", 2_400_000_000L, "۲٫۶",
            "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm",
            "https://modelscope.cn/models/litert-community/gemma-4-E2B-it-litert-lm/resolve/master/gemma-4-E2B-it.litertlm"
        ),
        STRONG(
            "Flash", "brain-strong.litertlm", 2_700_000_000L, "۲٫۸",
            "https://huggingface.co/litert-community/Qwen3.5-4B/resolve/main/Qwen3.5-4B_mixed_int4.litertlm",
            "https://modelscope.cn/models/litert-community/Qwen3.5-4B/resolve/master/Qwen3.5-4B_mixed_int4.litertlm"
        )
    }

    class Progress(val state: Int, val done: Long, val total: Long, val reason: Int = 0)

    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var engine: Engine? = null
    private var loaded: Kind? = null

    @Volatile var busy = false
        private set

    private fun memory(context: Context): Long {
        val info = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
        return info.totalMem
    }

    /** Phones sold as 6 GB report a little over 5 GB. */
    fun enoughRam(context: Context) = memory(context) >= 5_000_000_000L

    fun strongRam(context: Context) = memory(context) >= 7_000_000_000L

    private fun folder(context: Context) = context.getExternalFilesDir(null) ?: context.filesDir
    private fun model(context: Context, kind: Kind) = File(folder(context), kind.file)
    private fun part(context: Context) = File(folder(context), "brain.download")
    private fun prefs(context: Context) = context.getSharedPreferences("brain", Context.MODE_PRIVATE)
    private fun manager(context: Context) = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

    fun downloading(context: Context): Kind =
        if (prefs(context).getString("kind", null) == Kind.STRONG.name) Kind.STRONG else Kind.LIGHT

    fun installed(context: Context, kind: Kind): Boolean {
        finishDownload(context)
        return model(context, kind).length() >= kind.smallest
    }

    /** The brain that answers: the chosen one, otherwise whichever is there. */
    fun best(context: Context): Kind? {
        val chosen = prefs(context).getString("use", null)
        val order = if (chosen == Kind.STRONG.name) listOf(Kind.STRONG, Kind.LIGHT) else listOf(Kind.LIGHT, Kind.STRONG)
        return order.firstOrNull { (it == Kind.LIGHT || strongRam(context)) && installed(context, it) }
    }

    fun choose(context: Context, kind: Kind) = prefs(context).edit().putString("use", kind.name).apply()

    fun ready(context: Context) = best(context) != null

    private fun finishDownload(context: Context) {
        val kind = downloading(context)
        if (download(context).state == DownloadManager.STATUS_SUCCESSFUL && part(context).length() >= kind.smallest) {
            if (part(context).renameTo(model(context, kind))) choose(context, kind)
        }
    }

    fun download(context: Context): Progress {
        val id = prefs(context).getLong("id", -1)
        if (id < 0) return Progress(0, 0, 0)
        manager(context).query(DownloadManager.Query().setFilterById(id))?.use { c ->
            if (c.moveToFirst()) {
                return Progress(
                    c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
                    c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)),
                    c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)),
                    c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))
                )
            }
        }
        return Progress(0, 0, 0)
    }

    fun startDownload(context: Context, kind: Kind, mirror: Boolean) {
        cancelDownload(context)
        val request = DownloadManager.Request(Uri.parse(if (mirror) kind.mirror else kind.url))
            .setAllowedOverMetered(true)
            .setTitle("مغز Baby AI")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalFilesDir(context, null, "brain.download")
        prefs(context).edit().putString("kind", kind.name).putLong("id", manager(context).enqueue(request)).apply()
    }

    fun cancelDownload(context: Context) {
        val id = prefs(context).getLong("id", -1)
        if (id >= 0) manager(context).remove(id)
        prefs(context).edit().remove("id").apply()
        part(context).delete()
    }

    /** Copies a model file the user already has, for example one a friend sent. */
    fun import(context: Context, from: Uri, done: (Boolean) -> Unit) {
        val app = context.applicationContext
        Thread {
            val good = try {
                val temp = File(folder(app), "brain.import")
                app.contentResolver.openInputStream(from)!!.use { input ->
                    temp.outputStream().use { input.copyTo(it, 1 shl 20) }
                }
                val kind = if (temp.length() >= Kind.STRONG.smallest) Kind.STRONG else Kind.LIGHT
                val fits = temp.length() >= kind.smallest && (kind == Kind.LIGHT || strongRam(app))
                if (fits) temp.renameTo(model(app, kind)).also { if (it) choose(app, kind) } else {
                    temp.delete()
                    false
                }
            } catch (e: Exception) {
                false
            }
            main.post { done(good) }
        }.start()
    }

    /** Answers on the main thread; [done] gets null and the reason when the model fails. */
    fun ask(context: Context, system: String, words: String, done: (String?, String?) -> Unit) {
        val app = context.applicationContext
        busy = true
        worker.execute {
            var answer: String? = null
            var problem: String? = null
            try {
                val kind = best(app) ?: throw IllegalStateException("مغز دانلود نشده")
                // the strong model needs a fresh engine for every question
                if (engine != null && (loaded != kind || kind == Kind.STRONG)) {
                    engine?.close()
                    engine = null
                }
                val running = engine ?: Engine(
                    EngineConfig(
                        modelPath = model(app, kind).absolutePath,
                        backend = Backend.CPU(),
                        cacheDir = app.cacheDir.absolutePath
                    )
                ).also {
                    it.initialize()
                    engine = it
                    loaded = kind
                }
                running.createConversation(ConversationConfig(systemInstruction = Contents.of(system))).use {
                    answer = it.sendMessage(words).toString().trim()
                }
            } catch (e: Throwable) {
                problem = e.message?.take(80) ?: e.javaClass.simpleName
            }
            main.post {
                busy = false
                done(answer, problem)
            }
        }
    }
}
