package com.moj.assistant

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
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
class VoiceBox(private val context: Context, private val failed: (String) -> Unit) {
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
                if (!done.exists() || !File(dir, "model.onnx").exists()) {
                    if (context.assets.list("voice").isNullOrEmpty()) {
                        report("فایل صدا روی گوشی نیست، نسخه‌ی کامل را نصب کن")
                        return@execute
                    }
                    done.delete()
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
                        numThreads = 4
                    }
                }
                engine = OfflineTts(null, config)
                main.post { speak("آماده‌ام") {} }
            } catch (e: Throwable) {
                engine = null
                report("صدا بارگذاری نشد: ${e.message?.take(80)}")
            }
        }
    }

    private fun report(problem: String) {
        main.post { failed(problem) }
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
                report("صدا پخش نشد: ${e.message?.take(80)}")
            }
            main.post { if (mine == turn) after() }
        }
    }

    private fun play(samples: FloatArray, rate: Int, mine: Int) {
        if (samples.isEmpty()) return report("صدا ساخته نشد")
        val manager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (manager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0) {
            return report("صدای مدیای گوشی صفر است، زیادش کن")
        }
        val pcm = ShortArray(samples.size) { (samples[it].coerceIn(-1f, 1f) * 32767).toInt().toShort() }
        val smallest = AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(smallest, rate))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        try {
            track.play()
            var sent = 0
            while (sent < pcm.size && mine == turn) {
                val wrote = track.write(pcm, sent, minOf(pcm.size - sent, rate / 5))
                if (wrote <= 0) return report("پخش صدا خطا داد: $wrote")
                sent += wrote
            }
            // wait until the last part has actually been heard
            val end = System.currentTimeMillis() + 1500
            while (track.playbackHeadPosition < sent && System.currentTimeMillis() < end && mine == turn) Thread.sleep(30)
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
