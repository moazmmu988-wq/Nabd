package com.moaz.nabd

import androidx.compose.ui.graphics.Color
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

/**
 * The drawing, pinned by the numbers it is made of.
 *
 * [OrbMotion.at] is the same code the phone runs, asked for one exact instant: what the harness
 * freezes, what a screenshot shows, and what these tests check are all the same frame. The three
 * things pinned here are the three he sees:
 *
 *  - the gold means «it can hear you». With the microphone closed the orb is grey and its rings
 *    stop, because a deaf orb that looks awake is the lie he complained about.
 *  - a tick that appears is an event; a tick that was always there is a screenshot.
 *  - a frame asked for a state is that state, at the instant it was asked for.
 */
class OrbMotionTest {

    private val all = OrbState.values().toList()

    /** Warmth: how much red over blue. Gold is warm, the closed-microphone grey is not. */
    private fun warmth(c: Color) = c.red - c.blue

    @Test
    fun theListeningOrbIsGoldAndTheDeafOneIsGrey() {
        val listening = OrbMotion.at(OrbState.LISTENING, 1_000)
        val deaf = OrbMotion.at(OrbState.LISTENING, 1_000, muted = true)
        println(
            "NABD-COLOUR listening r=${listening.halo.red} g=${listening.halo.green} b=${listening.halo.blue} " +
                "deaf r=${deaf.halo.red} g=${deaf.halo.green} b=${deaf.halo.blue}"
        )
        assertTrue("the listening orb must be gold: warmth=${warmth(listening.halo)}", warmth(listening.halo) > 0.20f)
        assertTrue("a closed microphone must be grey: warmth=${warmth(deaf.halo)}", abs(warmth(deaf.halo)) < 0.10f)
        assertTrue("and the two must not be the same colour", warmth(listening.halo) - warmth(deaf.halo) > 0.20f)
    }

    /**
     * No rings leave a deaf orb — but only where hearing is the point. The grey belongs to the
     * states whose job is to listen: a finished command keeps its own colour and its own motion,
     * because nothing about it is pretending to hear him.
     */
    @Test
    fun aDeafOrbDrawsNoRingsWhereHearingIsThePoint() {
        val listening = all.filter { it.micLive }
        assertEquals("the states whose job is to hear him", 3, listening.size)
        for (s in listening) {
            val deaf = OrbMotion.at(s, 900, muted = true)
            assertEquals("$s: rings leaving a closed microphone", 0, deaf.rippleRings)
            assertEquals("$s: ring alpha with a closed microphone", 0f, deaf.rippleAlpha, 0.0001f)
            assertEquals("$s: ring phase with a closed microphone", 0f, deaf.ripplePhase, 0.0001f)
            assertTrue("$s must be drawn as deaf when the microphone is closed", deaf.muted)
        }
        for (s in all - listening.toSet()) {
            val frame = OrbMotion.at(s, 900, muted = true)
            assertTrue("$s is not a listening state, so it must not be drawn as deaf", !frame.muted)
            assertEquals("$s keeps its own light", OrbMotion.at(s, 900).halo, frame.halo)
        }
        assertTrue("the listening orb does draw its swell", OrbMotion.at(OrbState.LISTENING, 900).rippleRings > 0)
        assertTrue("the waiting orb knocks for his hand", OrbMotion.at(OrbState.WAITING, 900).rippleRings > 0)
        assertEquals("the resting orb draws none", 0, OrbMotion.at(OrbState.IDLE, 900).rippleRings)
    }

    /**
     * The tick and the bang draw themselves in. If they were already whole on the first frame,
     * a screenshot of a finished command and a screenshot of a command that just finished would
     * be the same picture — and the orb would be claiming a thing before it happened.
     */
    @Test
    fun aTickIsAnEventAndNotAScreenshot() {
        assertEquals("the success tick starts empty", 0f, OrbMotion.at(OrbState.SUCCESS, 0).markProgress, 0.001f)
        assertTrue("and is whole once it has drawn itself in", OrbMotion.at(OrbState.SUCCESS, 400).markProgress >= 0.999f)
        assertEquals("the error mark starts empty too", 0f, OrbMotion.at(OrbState.ERROR, 0).markProgress, 0.001f)
        for (s in all - setOf(OrbState.SUCCESS, OrbState.ERROR)) {
            assertEquals(
                "$s has no mark to draw in, so its frame is already whole",
                1f,
                OrbMotion.at(s, 0).markProgress,
                0.001f
            )
        }
    }

    /** A frozen frame is the frame it claims to be: same state, same clock, at any instant. */
    @Test
    fun aFrozenFrameIsTheFrameItClaimsToBe() {
        for (s in all) {
            for (t in listOf(0L, 137L, 900L, 3_000L)) {
                val f = OrbMotion.at(s, t)
                assertEquals("the frame is not the state it was asked for", s, f.state)
                assertEquals("the frame is not at the instant it was asked for", t.toFloat(), f.clock, 0.01f)
                assertTrue("$s at ${t}ms has no glow", f.glow >= 0f)
            }
        }
    }

    /** No state borrows the closed microphone's grey for its own light. */
    @Test
    fun everyStateHasItsOwnLightAndNoneOfThemIsTheDeafOne() {
        val off = OrbMotion.at(OrbState.IDLE, 1_000, muted = true).halo
        for (s in all) {
            val c = OrbMotion.at(s, 2_000).halo
            val distance = abs(c.red - off.red) + abs(c.green - off.green) + abs(c.blue - off.blue)
            println("NABD-HALO $s → r=${c.red} g=${c.green} b=${c.blue} (distance from grey $distance)")
            assertTrue("$s is drawn in the colour of a deaf orb", distance > 0.05f)
        }
    }
}
