package com.moaz.nabd

import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.io.ByteArrayOutputStream
import java.util.Locale

/** Records 16 kHz mono PCM and hands back a WAV, which is exactly what Gemini accepts. */
class Recorder {
    private var record: AudioRecord? = null
    private var thread: Thread? = null
    private val out = ByteArrayOutputStream()
    @Volatile private var running = false
    var error: String? = null
        private set

    fun start(): Boolean {
        error = null
        out.reset()
        val minBuf = try {
            AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        } catch (t: Throwable) {
            -1
        }
        if (minBuf <= 0) {
            error = "الميكروفون مش متاح على الجهاز."
            return false
        }
        val bufSize = maxOf(minBuf * 2, 8192)
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufSize
            )
        } catch (t: Throwable) {
            null
        }
        if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
            rec?.release()
            error = "مش قادر أفتح الميكروفون. اتأكد من إذن الميكروفون."
            return false
        }
        record = rec
        try {
            rec.startRecording()
        } catch (t: Throwable) {
            rec.release()
            record = null
            error = "مش قادر أفتح الميكروفون. اتأكد من إذن الميكروفون."
            return false
        }
        running = true
        thread = Thread {
            val buf = ByteArray(3200)
            while (running) {
                val n = try {
                    rec.read(buf, 0, buf.size)
                } catch (t: Throwable) {
                    -1
                }
                if (n > 0) out.write(buf, 0, n) else if (n < 0) break
            }
        }.also { it.start() }
        return true
    }

    /** Stops and returns a WAV, or null when nothing usable was captured. */
    fun stop(): ByteArray? {
        running = false
        thread?.let { runCatching { it.join(500) } }
        thread = null
        val rec = record
        record = null
        if (rec != null) {
            runCatching { rec.stop() }
            runCatching { rec.release() }
        }
        val pcm = out.toByteArray()
        out.reset()
        if (pcm.size < SAMPLE_RATE / 4) return null
        return wav(pcm, SAMPLE_RATE)
    }

    fun cancel() {
        running = false
        thread?.let { runCatching { it.join(200) } }
        thread = null
        record?.let {
            runCatching { it.stop() }
            runCatching { it.release() }
        }
        record = null
        out.reset()
    }

    companion object {
        const val SAMPLE_RATE = 16000

        /** Minimal RIFF/WAVE header, little-endian, 16-bit mono. */
        fun wav(pcm: ByteArray, sampleRate: Int): ByteArray {
            val out = ByteArrayOutputStream(pcm.size + 44)
            val dataLen = pcm.size
            val byteRate = sampleRate * 2
            fun le32(v: Int) {
                out.write(v and 0xFF); out.write((v shr 8) and 0xFF)
                out.write((v shr 16) and 0xFF); out.write((v shr 24) and 0xFF)
            }
            fun le16(v: Int) {
                out.write(v and 0xFF); out.write((v shr 8) and 0xFF)
            }
            out.write("RIFF".toByteArray())
            le32(36 + dataLen)
            out.write("WAVE".toByteArray())
            out.write("fmt ".toByteArray())
            le32(16)
            le16(1)
            le16(1)
            le32(sampleRate)
            le32(byteRate)
            le16(2)
            le16(16)
            out.write("data".toByteArray())
            le32(dataLen)
            out.write(pcm)
            return out.toByteArray()
        }
    }
}

/** Speaks the reply in Egyptian Arabic, with a callback when it finishes (or is unavailable). */
class Speaker(ctx: Context) {
    private val handler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var pending: (() -> Unit)? = null
    var ready = false
        private set

    init {
        tts = TextToSpeech(ctx.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val r = runCatching { tts?.setLanguage(Locale("ar", "EG")) }.getOrNull()
                ready = r != null && r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
                if (!ready) {
                    val fallback = runCatching { tts?.setLanguage(Locale("ar")) }.getOrNull()
                    ready = fallback != null && fallback != TextToSpeech.LANG_MISSING_DATA &&
                        fallback != TextToSpeech.LANG_NOT_SUPPORTED
                }
                tts?.setSpeechRate(0.98f)
                tts?.setPitch(1.0f)
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) = finish()
                    override fun onError(utteranceId: String?) = finish()
                })
            } else {
                ready = false
            }
        }
    }

    private fun finish() {
        handler.post {
            val cb = pending
            pending = null
            cb?.invoke()
        }
    }

    fun speak(text: String, onDone: () -> Unit) {
        val t = tts
        if (t == null || !ready || text.isBlank()) {
            onDone()
            return
        }
        pending = onDone
        val ok = runCatching {
            t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "nabd-" + System.nanoTime())
        }.getOrDefault(-1)
        if (ok != TextToSpeech.SUCCESS) {
            pending = null
            onDone()
        }
    }

    fun stop() {
        pending = null
        runCatching { tts?.stop() }
    }

    fun shutdown() {
        pending = null
        runCatching { tts?.stop() }
        runCatching { tts?.shutdown() }
        tts = null
    }
}
