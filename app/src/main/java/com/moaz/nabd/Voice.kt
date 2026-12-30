package com.moaz.nabd

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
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
import java.util.concurrent.atomic.AtomicBoolean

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

/** Asks for the audio path the way an assistant does, so nothing else grabs it mid-sentence. */
internal class AudioFocus(private val ctx: Context) {
    private var request: AudioFocusRequest? = null

    private fun attrs() = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANT)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    fun request() {
        val am = ctx.getSystemService(AudioManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val r = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                .setAudioAttributes(attrs())
                // A listener is mandatory the moment pause-on-duck is asked for.
                .setOnAudioFocusChangeListener { }
                .setWillPauseWhenDucked(true)
                .build()
            request = r
            runCatching { am.requestAudioFocus(r) }
        } else {
            @Suppress("DEPRECATION")
            runCatching { am.requestAudioFocus({ }, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT) }
        }
    }

    fun abandon() {
        val am = ctx.getSystemService(AudioManager::class.java) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            request?.let { runCatching { am.abandonAudioFocusRequest(it) } }
        } else {
            @Suppress("DEPRECATION")
            runCatching { am.abandonAudioFocus { } }
        }
        request = null
    }
}

/**
 * Plays 16-bit mono PCM and does not return until the device says it played every frame.
 * The old engine could be cut mid-sentence when something else took the audio path; writing
 * the whole buffer here and waiting on the playback head is what makes the sentence finish.
 */
object PcmPlayer {
    /** @return frames the device reports playing, or -1 when no track could be opened. */
    fun play(ctx: Context, pcm: ByteArray, sampleRate: Int, cancelled: () -> Boolean = { false }): Int {
        if (pcm.isEmpty()) return 0
        val minBuf = runCatching {
            AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        }.getOrDefault(4096)
        val bufSize = maxOf(minBuf, 8192)
        val track = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(bufSize)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()
            } else {
                @Suppress("DEPRECATION")
                AudioTrack(
                    AudioManager.STREAM_MUSIC, sampleRate, AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, bufSize, AudioTrack.MODE_STREAM
                )
            }
        }.getOrNull() ?: return -1

        val focus = AudioFocus(ctx)
        focus.request()
        try {
            track.play()
            val chunk = maxOf(2048, minBuf)
            var off = 0
            while (off < pcm.size) {
                if (cancelled()) break
                val n = minOf(chunk, pcm.size - off)
                val wrote = track.write(pcm, off, n)
                if (wrote <= 0) break
                off += wrote
            }
            val totalFrames = pcm.size / 2
            val deadline = System.currentTimeMillis() + 90_000
            while (!cancelled() && track.playbackHeadPosition < totalFrames && System.currentTimeMillis() < deadline) {
                Thread.sleep(15)
            }
            Thread.sleep(80)
            return track.playbackHeadPosition
        } finally {
            runCatching { track.stop() }
            runCatching { track.release() }
            focus.abandon()
        }
    }
}

/**
 * What he can switch off. The spoken reply is the one thing that could get in the way of a
 * command, so it is his to turn off, and the command path never depends on it.
 */
object VoicePrefs {
    private const val PREFS = "nabd"
    private const val KEY = "voice_on"

    fun enabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY, true)

    fun set(ctx: Context, on: Boolean) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY, on).apply()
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
        runCatching { rec.startListening(intent(ctx)) }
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

    companion object {
        fun intent(ctx: Context): Intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ar-EG")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "ar-EG")
            putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, "ar-EG")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            // He asked for it plainly: five seconds of quiet after he stops talking before the
            // microphone closes, so a pause in the middle of a sentence is not the end of it.
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 5_000L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 5_000L)
        }
    }
}

/**
 * The voice. Gemini's own speech model first, in a deep gruff Egyptian voice, played through
 * [PcmPlayer]; the device's engine only when there is no key or no network, and even then tuned
 * low and heavy rather than light.
 */
class Speaker(private val ctx: Context) {
    private val app = ctx.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val busy = AtomicBoolean(false)

    /** True while it is actually speaking: the mic ignores everything but the wake word then. */
    fun busy(): Boolean = busy.get()
    @Volatile private var generation = 0
    @Volatile private var pendingDone: (() -> Unit)? = null
    @Volatile var lastSource = "none"
        private set

    init {
        tts = TextToSpeech(app) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val t = tts ?: return@TextToSpeech
                var r = runCatching { t.setLanguage(Locale("ar", "EG")) }.getOrNull()
                if (r == TextToSpeech.LANG_MISSING_DATA || r == TextToSpeech.LANG_NOT_SUPPORTED) {
                    r = runCatching { t.setLanguage(Locale("ar")) }.getOrNull()
                }
                ttsReady = r != null && r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED
                t.setPitch(DEEP_PITCH)
                t.setSpeechRate(0.90f)
                runCatching { t.voices?.let { vs -> pickDeepest(vs)?.let { t.voice = it } } }
                t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                    override fun onStart(utteranceId: String?) {}
                    override fun onDone(utteranceId: String?) = finishDevice()
                    override fun onError(utteranceId: String?) = finishDevice()
                })
            }
        }
    }

    /** Prefers a male Arabic voice and, among those, the highest quality one the engine has. */
    private fun pickDeepest(voices: Set<android.speech.tts.Voice>): android.speech.tts.Voice? {
        val arabic = voices.filter { it.locale.language == "ar" && !it.isNetworkConnectionRequired }
        if (arabic.isEmpty()) return null
        val male = arabic.filter { it.name.contains("male", true) && !it.name.contains("female", true) }
        val pool = if (male.isNotEmpty()) male else arabic
        return pool.maxByOrNull { it.quality }
    }

    fun speak(rawText: String, onDone: (() -> Unit)? = null) {
        // Switched off means silent, and the caller's next step still runs immediately.
        if (rawText.isBlank() || !VoicePrefs.enabled(app)) { onDone?.invoke(); return }
        val text = Speech.spoken(rawText)
        // Order matters: stopPlayback bumps the generation to cancel whatever was playing, so the
        // new id has to be taken after it. Taking it first made every streamed reply look stale
        // from the first line and fall back to the phone's own voice, which is the light voice
        // he complained about.
        stopPlayback()
        val id = ++generation
        busy.set(true)
        val key = BuildConfig.GEMINI_API_KEY
        if (key.isBlank()) {
            speakWithDevice(text, id, onDone)
            return
        }
        // Sentence by sentence: the first words come out while the rest is still being made,
        // instead of building the whole answer, converting it, and only then starting.
        val chunks = Speech.sentences(text)
        // A LinkedBlockingQueue rejects null, so the end of the stream is a sentinel object:
        // offering null there threw a NullPointerException on the maker thread and killed the
        // whole app in the middle of a command.
        val queue = java.util.concurrent.LinkedBlockingQueue<Any>(2)
        val end = Any()
        val maker = Thread {
            for (c in chunks) {
                if (id != generation) break
                val a = runCatching { GeminiTts.synth(app, key, c) }.getOrNull()
                if (id != generation) break
                if (a == null || a.pcm.isEmpty()) {
                    queue.offer(end)
                    return@Thread
                }
                queue.offer(a)
            }
            queue.offer(end)
        }
        maker.isDaemon = true
        maker.name = "nabd-voice-maker"
        maker.start()

        val worker = Thread {
            // Whatever happens in here, the caller's next step runs exactly once: a turn that
            // never comes back leaves نَبْض waiting for a voice that already stopped.
            var handed = false
            fun hand() {
                if (handed) return
                handed = true
                busy.set(false)
                if (id == generation) main.post { onDone?.invoke() }
            }
            try {
                var playedAny = false
                var missing = false
                while (true) {
                    val item = queue.take()
                    if (item === end) break
                    val audio = item as GeminiTts.Audio
                    if (id != generation) return@Thread
                    lastSource = "gemini"
                    val frames = runCatching {
                        PcmPlayer.play(app, audio.pcm, audio.sampleRate) { id != generation }
                    }.getOrDefault(0)
                    if (frames < 0) { missing = true; break }
                    playedAny = true
                }
                if (id != generation) return@Thread
                if (!playedAny || missing) {
                    // No audio at all from the speech model: the device's own voice takes over.
                    main.post { speakWithDevice(text, id, onDone) }
                    handed = true
                    return@Thread
                }
                hand()
            } catch (t: Throwable) {
                NabdLog.record(app, "صوت", "الصوت وقع: " + (t.message ?: t.javaClass.simpleName))
                hand()
            }
        }
        worker.isDaemon = true
        worker.name = "nabd-voice"
        worker.start()
    }

    private fun speakWithDevice(text: String, id: Int, onDone: (() -> Unit)?) {
        val t = tts
        if (t == null || !ttsReady) {
            busy.set(false)
            onDone?.invoke()
            return
        }
        lastSource = "device"
        val voice = VoiceSettings(app)
        t.setPitch(voice.pitch)
        t.setSpeechRate(voice.rate)
        pendingDone = onDone
        val ok = runCatching {
            t.speak(text, TextToSpeech.QUEUE_FLUSH, null, "nabd-$id")
        }.getOrDefault(-1)
        if (ok != TextToSpeech.SUCCESS) {
            pendingDone = null
            busy.set(false)
            onDone?.invoke()
        }
    }

    /** The engine finished the sentence: hand the turn back once, on the main thread. */
    private fun finishDevice() {
        busy.set(false)
        main.post {
            val cb = pendingDone
            pendingDone = null
            cb?.invoke()
        }
    }

    private fun stopPlayback() {
        generation++
        busy.set(false)
        pendingDone = null
        runCatching { tts?.stop() }
    }

    fun stop() = stopPlayback()

    fun shutdown() {
        stopPlayback()
        runCatching { tts?.shutdown() }
        tts = null
    }

    companion object {
        /** Deeper and heavier than the engine's default; that default is what sounded light. */
        const val DEEP_PITCH = 0.68f
    }
}
