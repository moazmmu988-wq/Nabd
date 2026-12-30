package com.moaz.nabd

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The voice itself: Gemini's speech model, a real HTTPS call, the sample kept for the report,
 * and the whole clip played to its last frame rather than cut off part way.
 *
 * The call is to a live service on a shared CI key, so the key can run out of quota. A quota
 * refusal (429 / RESOURCE_EXHAUSTED) is not a fact about the app: it skips with a line that says
 * so, because a suite that is red every run for a reason nobody can fix is a suite nobody reads.
 * Any other failure — a wrong key, a broken request, a clip that stops early — still fails.
 */
@RunWith(AndroidJUnit4::class)
class VoiceTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun outOfQuota(t: Throwable?): Boolean {
        val m = t?.message.orEmpty()
        return m.contains("429") || m.contains("RESOURCE_EXHAUSTED", ignoreCase = true) ||
            m.contains("quota", ignoreCase = true)
    }

    @Test
    fun theVoiceIsRealAndPlaysToTheEnd() {
        val key = BuildConfig.GEMINI_API_KEY
        assertTrue("GEMINI_API_KEY is empty in this build", key.isNotBlank())
        val text = "أهلاً يا معاذ، أنا نبض. جاهز أساعدك في يومك، قولي عايز إيه."

        val models = GeminiTts.listModels(key)
        assertTrue("no speech model for this key", models.isNotEmpty())
        val model = GeminiTts.chooseModel(models)
        File(ctx.filesDir, "voice_model.txt").writeText(model ?: "none")

        var audio: GeminiTts.Audio? = null
        var last: Exception? = null
        for (attempt in 0 until 2) {
            try {
                audio = GeminiTts.synth(ctx, key, text)
                break
            } catch (e: Exception) {
                last = e
                // A quota refusal will not clear by trying again in a minute; anything else might.
                if (!outOfQuota(e)) break
                Thread.sleep(10_000)
            }
        }

        if (audio == null && outOfQuota(last)) {
            File(ctx.filesDir, "voice_skipped.txt").writeText("quota: ${last?.message}")
            println("NABD-VOICE skipped: the CI key has no quota left, so the voice was never tested: ${last?.message}")
            assumeTrue(
                "the Gemini key has no quota left (429). Nothing about the voice path was proven here; " +
                    "it is the key, not the app: ${last?.message}",
                false
            )
        }

        assertTrue("no audio came back: ${last?.message}", audio != null)
        val clip = audio!!
        assertTrue("no audio came back", clip.pcm.size > 20_000)
        File(ctx.filesDir, "voice_sample.wav").writeBytes(Wav.build(clip.pcm, clip.sampleRate))
        File(ctx.filesDir, "voice_stats.txt").writeText(
            "model=$model voice=Algenib rate=${clip.sampleRate} bytes=${clip.pcm.size} " +
                "seconds=${clip.pcm.size / 2 / clip.sampleRate}"
        )

        val frames = clip.pcm.size / 2
        val played = PcmPlayer.play(ctx, clip.pcm, clip.sampleRate)
        File(ctx.filesDir, "voice_played.txt").writeText("played=$played of=$frames")
        println("NABD-VOICE played=$played of=$frames frames model=$model")
        assertTrue("the voice stopped early: $played of $frames frames", played >= frames - 480)
    }
}
