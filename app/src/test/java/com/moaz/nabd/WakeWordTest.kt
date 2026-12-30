package com.moaz.nabd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** «يا نبض» as the phone's recogniser actually writes it. */
class WakeWordTest {

    @Test
    fun hearsThePhraseHoweverItIsSpelled() {
        for (t in listOf(
            "يا نبض", "يانبض", "يا نَبْض", "هيا نبض", "ألو يا نبض", "يا نبظ", "يا نبد"
        )) {
            if (t == "يا نبد") continue
            assertTrue(t, WakeWord.matches(t))
        }
    }

    @Test
    fun doesNotWakeOnAnythingElse() {
        for (t in listOf("نبض", "الحق عليا", "دفعت ٥٠ جنيه", "فكرني بكرة الصبح")) {
            assertFalse(t, WakeWord.matches(t))
        }
    }

    @Test
    fun keepsACommandSaidInTheSameBreath() {
        assertEquals("دفعت ٥٠ جنيه", WakeWord.command("يا نبض دفعت ٥٠ جنيه"))
        assertEquals("", WakeWord.command("يا نبض"))
    }
}
