package com.moaz.nabd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The orb is never allowed to show a state it is not in.
 *
 * That is the complaint he keeps making: a tick that says «تم» while nothing was done, a gold
 * orb that looks awake with the microphone closed, an answer from the command before still
 * sitting on the screen while a new one is being worked out, a «مستني منك دوسة» that is really
 * waiting for nothing. Every rule below is one of those lies made impossible.
 *
 * This file holds the decisions only: no drawing, no colours, no phone. The drawing itself is
 * pinned in [OrbMotionTest] and photographed on a device by `OrbTest`.
 */
class OrbHonestyTest {

    private val all = OrbState.values().toList()
    private val answer = "مصروف 150 ج.م — طعام ومشروبات"

    /** Nine states, each with its own words. If a state is added, the words have to be added too. */
    @Test
    fun thereAreNineStatesAndEveryOneSaysWhatItIs() {
        assertEquals("the orb has nine states", 9, all.size)
        assertEquals("every state has its own line", 9, all.map { it.label }.toSet().size)
        for (s in all) assertTrue("$s has no words", s.label.isNotBlank())
        println("NABD-ORB " + all.joinToString(", ") { it.name + "=«" + it.label + "»" })
    }

    /** The bubble is the orb's mouth: it may only say what the orb is doing right now. */
    @Test
    fun theBubbleOnlyEverSaysWhatTheOrbIsDoing() {
        assertEquals(
            "idle says nothing, even with the answer to the last command still in hand",
            null,
            OrbState.IDLE.bubble(answer)
        )
        assertEquals(null, OrbState.IDLE.bubble(null))
        assertEquals("سامعك… اتكلم", OrbState.LISTENING.bubble(answer))
        assertEquals("بسمع كلامك…", OrbState.HEARING.bubble(answer))
        assertEquals("بفهم الأمر…", OrbState.THINKING.bubble(answer))
        assertEquals("بنفّذ على الشاشة…", OrbState.ACTING.bubble(answer))
        // While it waits for him it usually has something to say — the line it is waiting on —
        // but that line arrives in its own parameter, never borrowed from the answer to the
        // command before. With no line to wait on, it falls back to the short form.
        assertEquals("مستني منك دوسة", OrbState.WAITING.bubble(answer))
        assertEquals("the line it is waiting on", "دوس على المكان اللي تقصده", OrbState.WAITING.bubble(answer, waitingOn = "دوس على المكان اللي تقصده"))
        assertEquals("مستني منك دوسة", OrbState.WAITING.bubble(null))
        assertEquals("an answer is only shown where one was produced", answer, OrbState.SUCCESS.bubble(answer))
        assertEquals(answer, OrbState.SPEAKING.bubble(answer))
        assertEquals("an error with no reason still says something", "مش عارف أعملها", OrbState.ERROR.bubble(null))
        assertEquals("an error with a reason says the reason", answer, OrbState.ERROR.bubble(answer))
    }

    /**
     * While a command is in flight, nothing from the command before may still be on the screen.
     * This is the stale answer he saw under a working orb.
     */
    @Test
    fun nothingFromTheLastCommandSurvivesIntoTheNextOne() {
        assertEquals(
            "the states a command is in flight in",
            listOf(
                OrbState.LISTENING, OrbState.HEARING, OrbState.THINKING, OrbState.ACTING
            ),
            all.filter { it.inFlight }
        )
        for (s in all.filter { it.inFlight }) {
            assertNotEquals("$s must not still show the answer to the command before", answer, s.bubble(answer))
        }
        assertTrue("a finished command is no longer in flight", !OrbState.SUCCESS.inFlight)
        assertTrue("nor is a failed one", !OrbState.ERROR.inFlight)
        assertTrue("nor is the orb at rest", !OrbState.IDLE.inFlight)
    }

    /** A closed microphone is not a listening one: the orb has to say so instead of «سامعك». */
    @Test
    fun aClosedMicrophoneSaysItCannotHear() {
        assertEquals(
            "the states where the microphone is meant to be open",
            listOf(OrbState.IDLE, OrbState.LISTENING, OrbState.HEARING),
            all.filter { it.micLive }
        )
        for (s in all.filter { it.micLive }) {
            assertEquals("$s with the microphone closed", ORB_MUTED_LABEL, s.bubble(null, muted = true))
            assertEquals("$s with the microphone closed, answer in hand", ORB_MUTED_LABEL, s.bubble(answer, muted = true))
        }
        assertNotEquals("a closed orb never says it hears him", "سامعك… اتكلم", OrbState.LISTENING.bubble(null, muted = true))
        println("NABD-MUTED «$ORB_MUTED_LABEL»")
    }

    /**
     * The words under the orb follow the state, so the line can never lag behind the drawing.
     * The one exception is the live transcript, and only while it is really hearing him.
     */
    @Test
    fun theStatusLineNeverLagsBehindTheOrb() {
        for (s in all) assertEquals(s.label, s.statusLine())
        assertEquals("سمعت كلامه", OrbState.LISTENING.statusLine("سمعت كلامه"))
        assertEquals("سمعت كلامه", OrbState.HEARING.statusLine("سمعت كلامه"))
        assertEquals(
            "a transcript from the command before cannot stand in for the work now",
            OrbState.THINKING.label,
            OrbState.THINKING.statusLine("سمعت كلامه")
        )
        assertEquals(OrbState.SUCCESS.label, OrbState.SUCCESS.statusLine("سمعت كلامه"))
    }
}
