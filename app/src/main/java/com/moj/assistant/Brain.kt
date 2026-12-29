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
    private const val URL =
        "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm"
    private const val SMALLEST = 2_400_000_000L

    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var engine: Engine? = null

    @Volatile var busy = false
        private set

    /** Phones sold as 6 GB report a little over 5 GB. */
    fun enoughRam(context: Context): Boolean {
        val info = ActivityManager.MemoryInfo()
        (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(info)
        return info.totalMem >= 5_000_000_000L
    }

    private fun folder(context: Context) = context.getExternalFilesDir(null) ?: context.filesDir
    private fun model(context: Context) = File(folder(context), "brain.litertlm")
    private fun part(context: Context) = File(folder(context), "brain.download")
    private fun prefs(context: Context) = context.getSharedPreferences("brain", Context.MODE_PRIVATE)
    private fun manager(context: Context) = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

    fun ready(context: Context): Boolean {
        if (model(context).length() >= SMALLEST) return true
        val (state, _) = download(context)
        if (state == DownloadManager.STATUS_SUCCESSFUL && part(context).length() >= SMALLEST) {
            return part(context).renameTo(model(context))
        }
        return false
    }

    /** The state of the download and how far it is, in percent. */
    fun download(context: Context): Pair<Int, Int> {
        val id = prefs(context).getLong("id", -1)
        if (id < 0) return 0 to 0
        manager(context).query(DownloadManager.Query().setFilterById(id))?.use { c ->
            if (c.moveToFirst()) {
                val state = c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                val done = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR))
                val all = c.getLong(c.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES))
                return state to if (all > 0) (done * 100 / all).toInt() else 0
            }
        }
        return 0 to 0
    }

    fun startDownload(context: Context) {
        cancelDownload(context)
        val request = DownloadManager.Request(Uri.parse(URL))
            .setTitle("مغز Baby AI")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalFilesDir(context, null, "brain.download")
        prefs(context).edit().putLong("id", manager(context).enqueue(request)).apply()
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
                if (temp.length() >= SMALLEST) temp.renameTo(model(app)) else {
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
                val running = engine ?: Engine(
                    EngineConfig(
                        modelPath = model(app).absolutePath,
                        backend = Backend.CPU(),
                        cacheDir = app.cacheDir.absolutePath
                    )
                ).also {
                    it.initialize()
                    engine = it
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
