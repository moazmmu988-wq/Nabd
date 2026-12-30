package com.moaz.nabd

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The real thing, from the device: the key baked in at build time, a real HTTPS call,
 * a text answer and an audio answer to a real spoken WAV.
 */
@RunWith(AndroidJUnit4::class)
class GeminiLiveTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun hasArabic(s: String) = s.any { it in '\u0600'..'\u06FF' }

    @Test
    fun keyIsPresent() {
        assertTrue("GEMINI_API_KEY is empty in this build", BuildConfig.GEMINI_API_KEY.isNotBlank())
    }

    @Test
    fun modelsAndTextExchange() {
        val key = BuildConfig.GEMINI_API_KEY
        val models = Gemini.listModels(key)
        assertTrue("no usable model for this key", models.isNotEmpty())
        val model = Gemini.chooseModel(models)
        val reply = Gemini.reply(key, model, null, "قولي أهلاً بالعامية المصرية في جملة قصيرة.")
        File(ctx.filesDir, "gemini_text_reply.txt").writeText(model + "\n" + reply)
        assertTrue("empty reply", reply.isNotBlank())
        assertTrue("reply is not Arabic: $reply", hasArabic(reply))
    }

    @Test
    fun audioExchange() {
        val key = BuildConfig.GEMINI_API_KEY
        val wav = InstrumentationRegistry.getInstrumentation().context.assets.open("voice_test.wav")
            .use { it.readBytes() }
        assertTrue("test wav missing", wav.size > 10_000)
        val model = Gemini.chooseModel(Gemini.listModels(key))
        val reply = Gemini.reply(key, model, wav)
        File(ctx.filesDir, "gemini_audio_reply.txt").writeText(model + "\n" + reply)
        assertTrue("empty audio reply", reply.isNotBlank())
        assertTrue("audio reply is not Arabic: $reply", hasArabic(reply))
    }
}
