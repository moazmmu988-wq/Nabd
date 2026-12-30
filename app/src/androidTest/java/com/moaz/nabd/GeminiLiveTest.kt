package com.moaz.nabd

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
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

    /** A shared CI key can run out of quota. That is the key, not the app: it skips, loudly. */
    private fun skipIfOutOfQuota(t: Throwable) {
        val m = t.message.orEmpty()
        val quota = m.contains("429") || m.contains("RESOURCE_EXHAUSTED", ignoreCase = true) ||
            m.contains("quota", ignoreCase = true)
        println("NABD-GEMINI " + (if (quota) "out of quota: " else "failed: ") + m)
        assumeTrue("the Gemini key has no quota left (429); this is the key, not the app: $m", !quota)
    }

    @Test
    fun keyIsPresent() {
        assertTrue("GEMINI_API_KEY is empty in this build", BuildConfig.GEMINI_API_KEY.isNotBlank())
    }

    @Test
    fun modelsAndTextExchange() {
        val key = BuildConfig.GEMINI_API_KEY
        val models = try { Gemini.listModels(key) } catch (e: Exception) { skipIfOutOfQuota(e); emptyList() }
        assertTrue("no usable model for this key", models.isNotEmpty())
        val model = Gemini.chooseModel(models)
        val reply = try {
            Gemini.reply(key, model, null, "قولي أهلاً بالعامية المصرية في جملة قصيرة.")
        } catch (e: Exception) {
            skipIfOutOfQuota(e)
            ""
        }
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
        val model = try { Gemini.chooseModel(Gemini.listModels(key)) } catch (e: Exception) { skipIfOutOfQuota(e); "" }
        val reply = try {
            Gemini.reply(key, model, wav)
        } catch (e: Exception) {
            skipIfOutOfQuota(e)
            ""
        }
        File(ctx.filesDir, "gemini_audio_reply.txt").writeText(model + "\n" + reply)
        assertTrue("empty audio reply", reply.isNotBlank())
        assertTrue("audio reply is not Arabic: $reply", hasArabic(reply))
    }
}
