package com.moaz.nabd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The microphone storm he reported: «بيفتح المايكروفون عشرين مره في اللحظه». These tests pin the
 * gate so it cannot come back, without needing a phone that misbehaves.
 */
class MicGateTest {

    @Test
    fun twentyDemandsInOneInstantOpenTheMicrophoneOnce() {
        val gate = MicGate()
        val now = 5_000L
        var opened = 0
        repeat(20) {
            // Every path in the service asking at the same moment: the error callback, the
            // results callback, the turn ending, the wake word.
            if (gate.waitBefore(0L, now) == 0L) {
                gate.onArm(now)
                opened++
            }
        }
        assertEquals("the microphone must open once, not twenty times", 1, opened)
    }

    @Test
    fun aWholeMinuteOfFailuresCannotBecomeAStorm() {
        val gate = MicGate()
        var now = 0L
        var opened = 0
        while (now < 60_000L) {
            if (!gate.gaveUp && gate.waitBefore(0L, now) == 0L) {
                gate.onArm(now)
                opened++
                // The recogniser fails the instant it starts, every time.
                gate.onError(now + 20L)
            }
            now += 50L
        }
        // Six failures in a row is the give-up point, and the first attempt is not a failure,
        // so the whole minute costs at most seven opens - instead of the twenty in an instant
        // he reported.
        assertTrue("opened $opened times in a minute", opened <= 7)
        assertTrue("after six failures in a row it must stop trying", gate.gaveUp)
    }

    @Test
    fun aBurstOfErrorsInsideOneSecondCountsAsOneFailure() {
        val gate = MicGate()
        gate.onArm(0L)
        // Twenty errors in the same second: the recogniser thrashing, not twenty separate
        // failures. It must not give up on the strength of one bad second.
        repeat(20) { gate.onError(100L) }
        assertFalse(gate.gaveUp)
    }

    @Test
    fun aWorkingSessionClearsWhatCameBefore() {
        val gate = MicGate()
        gate.onArm(0L)
        repeat(5) { gate.onError(2_000L + it * 2_000L) }
        gate.onWorking()
        // The next failure starts a fresh count, so it takes six more to give up.
        assertFalse(gate.onError(30_000L))
    }

    @Test
    fun aFreshServiceStartsListeningEvenIfTheLastOneGaveUp() {
        val gate = MicGate()
        gate.onArm(1_000L)
        repeat(6) { gate.onError(3_000L + it * 2_000L) }
        assertTrue("it gave up in the previous life", gate.gaveUp)

        // The service is created again - he turned the circle on, or the app started it.
        gate.onFreshStart()
        assertFalse("a new service must be able to listen", gate.gaveUp)
        // The floor still holds, so a restart loop cannot open the microphone repeatedly: the
        // new service opens it once and the next demand inside 1.2s waits.
        gate.onArm(20_000L)
        assertTrue(
            "the floor survives a fresh start",
            gate.waitBefore(0L, 20_500L) > 0L
        )
    }

    @Test
    fun aTapOpensImmediatelyEvenAfterItGaveUp() {
        val gate = MicGate()
        var now = 1_000L
        gate.onArm(now)
        repeat(6) {
            now += 2_000L
            gate.onError(now)
        }
        assertTrue(gate.gaveUp)
        gate.onDeliberate()
        assertEquals("a tap waits for nothing", 0L, gate.waitBefore(0L, now))
        assertFalse(gate.gaveUp)
    }
}
