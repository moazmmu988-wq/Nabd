package com.moaz.nabd

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.io.ByteArrayOutputStream
import java.util.Locale

/** Little-endian 16-bit mono WAV, used when audio goes to Gemini instead of the recogniser. */
object Wav {
    fun build(pcm: ByteArray, sampleRate: Int): ByteArray {
        val out = ByteArrayOutputStream(pcm.size + 44)
        val dataLen = pcm.size
        fun le32(v: Int) {
            out.write(v and 0xFF); out.write((v shr 8) and 0xFF)
            out.write((v shr 16) and 0xFF); out.write((v shr 24) and 0xFF)
        }
        fun le16(v: Int) {
            out.write(v and 0xFF); out.write((v shr 8) and 0xFF)
        }
        out.write("RIFF".toByteArray()); le32(36 + dataLen); out.write("WAVE".toByteArray())
        out.write("fmt ".toByteArray()); le32(16); le16(1); le16(1)
        le32(sampleRate); le32(sampleRate * 2); le16(2); le16(16)
        out.write("data".toByteArray()); le32(dataLen); out.write(pcm)
        return out.toByteArray()
    }
}

/** Egyptian Arabic speech recognition, the phone's own engine. */
class Listener(
    private val ctx: Context,
    private val onPartial: (String) -> Unit,
    private val onText: (String) -> Unit,
    private val onError: (String) -> Unit
) {
    private var sr: SpeechRecognizer? = null
    var listening = false
        private set

    fun start() {
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) {
            onError("التعرف على الكلام مش متاح على الجهاز")
            return
        }
        destroy()
        val rec = SpeechRecognizer.createSpeechRecognizer(ctx)
        sr = rec
        rec.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {}
            override fun onEvent(eventType: Int, params: Bundle?) {}

            override fun onPartialResults(partialResults: Bundle?) {
                partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.let(onPartial)
            }

            override fun onResults(results: Bundle?) {
                listening = false
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()
                if (text.isNullOrBlank()) onError("مسمعتش حاجة") else onText(text)
            }

            override fun onError(error: Int) {
                listening = false
                val msg = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> "مسمعتش حاجة"
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "مفيش اتصال بالإنترنت"
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "محتاج إذن الميكروفون"
                    else -> "مش قادر أسمعك"
                }
                onError(msg)
            }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-EG")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ar-EG")
            putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, "ar-EG")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
        }
        runCatching { rec.startListening(intent) }
        listening = true
    }

    fun stop() {
        runCatching { sr?.stopListening() }
    }

    fun destroy() {
        runCatching { sr?.destroy() }
        sr = null
        listening = false
    }
}

/** Speaks in Egyptian Arabic with the device's own TTS. */
class Speaker(ctx: Context) {
    private val handler = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var pending: (() -> Unit)? = null
    var ready = false
        private set

    init {
        tts = TextToSpeech(ctx.applicationContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                var r = runCatching { tts?.setLanguage(Locale("ar", "EG")) }.getOrNull()
                if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                    r = runCatching { tts?.setLanguage(Locale("ar")) }.getOrNull()
                }
                ready = r != null && r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
                tts?.setSpeechRate(0.98f)
                tts?.setPitch(1.0f)
                tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) = finish()
                    override fun onError(utteranceId: String?) = finish()
                })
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

    fun speak(text: String, onDone: (() -> Unit)? = null) {
        val t = tts
        if (t == null || !ready || text.isBlank()) {
            onDone?.invoke()
            return
        }
        pending = onDone
        val ok = runCatching { t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "nabd-" + System.nanoTime()) }
            .getOrDefault(-1)
        if (ok != TextToSpeech.SUCCESS) {
            pending = null
            onDone?.invoke()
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
