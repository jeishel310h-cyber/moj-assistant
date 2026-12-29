package com.moj.assistant

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File
import java.util.concurrent.Executors

/** A Persian male voice that runs inside the app, without internet. */
class VoiceBox(private val context: Context, private val failed: () -> Unit) {
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var engine: OfflineTts? = null
    @Volatile private var turn = 0
    // sentences already made are kept, so they play at once the next time
    private val ready = HashMap<String, Pair<FloatArray, Int>>()

    init {
        worker.execute {
            try {
                val dir = File(context.filesDir, "voice")
                val done = File(context.filesDir, "voice.ok")
                if (!done.exists()) {
                    dir.deleteRecursively()
                    copy("voice", dir)
                    done.createNewFile()
                }
                val vits = OfflineTtsVitsModelConfig().apply {
                    model = File(dir, "model.onnx").absolutePath
                    tokens = File(dir, "tokens.txt").absolutePath
                    dataDir = File(dir, "espeak-ng-data").absolutePath
                }
                val config = OfflineTtsConfig().apply {
                    model = OfflineTtsModelConfig().apply {
                        this.vits = vits
                        numThreads = 2
                    }
                }
                engine = OfflineTts(null, config)
                for (words in listOf("باشه", "بستم", "متوجه نشدم")) make(words)
            } catch (e: Throwable) {
                engine = null
                main.post { failed() }
            }
        }
    }

    private fun make(words: String): Pair<FloatArray, Int>? {
        ready[words]?.let { return it }
        val audio = engine?.generate(words, 0, 1.0f) ?: return null
        if (ready.size > 60) ready.clear()
        return (audio.samples to audio.sampleRate).also { ready[words] = it }
    }

    private fun copy(path: String, target: File) {
        val children = context.assets.list(path) ?: emptyArray()
        if (children.isEmpty()) {
            target.parentFile?.mkdirs()
            context.assets.open(path).use { input -> target.outputStream().use { input.copyTo(it) } }
        } else {
            target.mkdirs()
            for (child in children) copy("$path/$child", File(target, child))
        }
    }

    fun stop() {
        turn++
    }

    /** Speaks the words, then calls [after] on the main thread. */
    fun speak(words: String, after: () -> Unit) {
        val mine = ++turn
        worker.execute {
            try {
                if (mine == turn) {
                    val audio = make(words)
                    if (audio != null && mine == turn) play(audio.first, audio.second, mine)
                }
            } catch (e: Throwable) {
            }
            main.post { if (mine == turn) after() }
        }
    }

    private fun play(samples: FloatArray, rate: Int, mine: Int) {
        if (samples.isEmpty()) return
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(samples.size * 4)
            .setTransferMode(AudioTrack.MODE_STATIC)
            .build()
        try {
            track.write(samples, 0, samples.size, AudioTrack.WRITE_BLOCKING)
            track.play()
            val end = System.currentTimeMillis() + samples.size * 1000L / rate + 200
            while (System.currentTimeMillis() < end && mine == turn) Thread.sleep(40)
        } finally {
            track.release()
        }
    }

    fun close() {
        turn++
        worker.execute {
            engine?.release()
            engine = null
        }
        worker.shutdown()
    }
}
