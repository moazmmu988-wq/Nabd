package com.moaz.nabd

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The voice itself: Gemini's speech model, a real HTTPS call, the sample kept for the report,
 * and the whole clip played to its last frame rather than cut off part way.
 */
@RunWith(AndroidJUnit4::class)
class VoiceTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun theVoiceIsRealAndPlaysToTheEnd() {
        val key = BuildConfig.GEMINI_API_KEY
        assertTrue("GEMINI_API_KEY is empty in this build", key.isNotBlank())
        val text = "أهلاً يا معاذ، أنا نبض. جاهز أساعدك في يومك، قولي عايز إيه."

        val models = GeminiTts.listModels(key)
        assertTrue("no speech model for this key", models.isNotEmpty())
        val model = GeminiTts.chooseModel(models)
        File(ctx.filesDir, "voice_model.txt").writeText(model ?: "none")

        val audio = GeminiTts.synth(ctx, key, text)
        assertTrue("no audio came back", audio.pcm.size > 20_000)
        File(ctx.filesDir, "voice_sample.wav").writeBytes(Wav.build(audio.pcm, audio.sampleRate))
        File(ctx.filesDir, "voice_stats.txt").writeText(
            "model=$model voice=Algenib rate=${audio.sampleRate} bytes=${audio.pcm.size} " +
                "seconds=${audio.pcm.size / 2 / audio.sampleRate}"
        )

        val frames = audio.pcm.size / 2
        val played = PcmPlayer.play(ctx, audio.pcm, audio.sampleRate)
        File(ctx.filesDir, "voice_played.txt").writeText("played=$played of=$frames")
        assertTrue("the voice stopped early: $played of $frames frames", played >= frames - 480)
    }
}
