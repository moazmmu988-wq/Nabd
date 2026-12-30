package com.moaz.nabd

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The speaker's contract, independent of which voice ends up playing:
 *
 *  - speak() must never take the app down, whatever the synth threads do with the stream;
 *  - the turn must come back exactly once, even when there is no voice at all.
 *
 * Both of these were real crashes/strands tonight: a null offered to the stream queue killed the
 * process on the maker thread, and a reply that never handed the turn back left نَبْض waiting on
 * a voice that had already stopped. This test is the net under both.
 */
@RunWith(AndroidJUnit4::class)
class SpeakerTest {

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun speakingNeverKillsTheAppAndAlwaysHandsTheTurnBack() {
        VoicePrefs.set(ctx, true)
        val speaker = Speaker(ctx)
        val handed = java.util.concurrent.atomic.AtomicInteger(0)
        val finished = java.util.concurrent.CountDownLatch(1)

        speaker.speak("اختبار الصوت، جملة واحدة بس.") {
            handed.incrementAndGet()
            finished.countDown()
        }

        val came = finished.await(25, java.util.concurrent.TimeUnit.SECONDS)
        // The process is still alive to assert this: the synth threads did not kill it.
        assertTrue("the turn never came back from the voice", came)
        Thread.sleep(500)
        assertTrue("the turn came back more than once", handed.get() == 1)
        assertTrue("the speaker still thinks it is talking", !speaker.busy())
        speaker.shutdown()
    }
}
