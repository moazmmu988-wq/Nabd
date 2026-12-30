package com.moaz.nabd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * «البطارية كام» then «الصوت كام» in the same instant: both must be answered, in the order he
 * said them, and the turn must end listening rather than deaf.
 *
 * The last line of the first test is the one that matters for the deaf bubble: once the burst is
 * drained the queue is empty, so the service has nothing left to run and returns to listening
 * instead of sitting on a swallowed command.
 */
class CommandQueueTest {

    @Test
    fun twoCommandsInTheSameInstantAreBothKeptAndAnsweredInOrder() {
        val queue = CommandQueue()
        val first = queue.offer("البطارية كام")
        val second = queue.offer("الصوت كام")
        assertEquals("both are waiting", 2, second)
        assertEquals(1, first)

        assertEquals("the first one he said runs first", "البطارية كام", queue.next())
        assertEquals("the second one is still there, not dropped", "الصوت كام", queue.next())
        assertTrue("the burst is finished, so the turn ends listening", queue.isEmpty())
        assertNull(queue.next())
    }

    @Test
    fun aBurstOfTenDoesNotQueueForAMinute() {
        val queue = CommandQueue(max = 3)
        repeat(10) { queue.offer("أمر $it") }
        assertEquals(3, queue.size)
        // The newest three survive: he has moved on from the first ones.
        assertEquals("أمر 7", queue.next())
        assertEquals("أمر 8", queue.next())
        assertEquals("أمر 9", queue.next())
        assertTrue(queue.isEmpty())
    }

    @Test
    fun theSameWordsTwiceInOneBreathAreOneCommand() {
        val queue = CommandQueue()
        queue.offer("دفعت خمسين جنيه")
        queue.offer("دفعت خمسين جنيه")
        assertEquals(1, queue.size)
        assertEquals("دفعت خمسين جنيه", queue.next())
    }

    @Test
    fun blankHearingQueuesNothing() {
        val queue = CommandQueue()
        assertEquals(0, queue.offer("   "))
        assertTrue(queue.isEmpty())
    }

    @Test
    fun stoppingClearsTheBurst() {
        val queue = CommandQueue()
        queue.offer("أمر")
        queue.clear()
        assertTrue(queue.isEmpty())
    }
}
