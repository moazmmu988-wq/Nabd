package com.moaz.nabd

import com.moaz.nabd.Egyptian.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The eight things the 21:20 hunt found, each pinned to the sentence that broke it.
 *
 * These are not preferences. Every line below is a defect he hit on the phone: a reminder for an
 * hour that does not exist, a reminder whose own text is «نبهني بعد ساعة», a money question that
 * went to the model, a task called «مهمة», a timer whose verbs did nothing, a log that answered
 * with the orb's own blinking, and a permission dialog that opened because «كلم» sits inside
 * «الكلام».
 *
 * The two fixes that need Android at runtime (the WhatsApp install check, and the timer reading
 * the saved list instead of a shape the app no longer writes) are held by
 * [com.moaz.nabd.TimerService] and [com.moaz.nabd.Device] and cannot run here; the parser half of
 * every defect is here so it cannot regress quietly.
 */
class HuntEightTest {

    private fun kindOf(sentence: String): Kind = Egyptian.parse(sentence).kind

    // ---- 5: an hour that cannot exist is a question, not 11pm ----

    @Test
    fun `an hour that cannot exist is refused instead of clamped`() {
        assertNull(Egyptian.clockTime("فكرني بكرة الساعة 25"))
        assertNull(Egyptian.clockTime("فكرني الساعة 25"))
        assertNull(Egyptian.clockTime("فكرني الساعة 9:75"))
    }

    @Test
    fun `the hours he does say are still read`() {
        assertEquals(9 to 0, Egyptian.clockTime("فكرني بكرة الساعة 9"))
        assertEquals(9 to 30, Egyptian.clockTime("فكرني الساعة 9:30"))
        assertEquals(21 to 0, Egyptian.clockTime("فكرني الساعة 9 بالليل"))
        assertEquals(0 to 0, Egyptian.clockTime("فكرني الساعة 12 الصبح"))
        assertEquals(9 to 30, Egyptian.clockTime("فكرني الساعة 9 ونص"))
        assertEquals(9 to 45, Egyptian.clockTime("فكرني الساعة 10 الا ربع"))
        assertNull(Egyptian.clockTime("فكرني بكرة"))
    }

    // ---- 6: a reminder whose text is the asking is not a reminder ----

    @Test
    fun `a reminder of nothing but a time leaves no subject`() {
        assertEquals("", Egyptian.reminderSubject("نبهني بعد ساعة"))
        assertEquals("", Egyptian.reminderSubject("فكرني بكرة الساعة 9"))
    }

    @Test
    fun `the subject of a reminder survives the time being taken out`() {
        assertEquals("أجيب دوا", Egyptian.reminderSubject("فكرني بكرة الساعة 9 أجيب دوا"))
        assertEquals("أكلم روري", Egyptian.reminderSubject("نبهني بعد ساعة أكلم روري"))
    }

    // ---- 7: the money question without the word «صرفت» ----

    @Test
    fun `his money question is answered, not handed to the model`() {
        assertEquals(Kind.MY_MONEY, kindOf("ايه مالي"))
        assertEquals(Kind.MY_MONEY, kindOf("فلوسي راحت فين"))
        assertEquals(Kind.MY_MONEY, kindOf("مصاريفي كام"))
        assertEquals(Kind.SPEND, kindOf("صرفت كام النهاردة"))
    }

    @Test
    fun `the money question keeps the period he said`() {
        val today = Egyptian.parse("فلوسي كام النهاردة")
        assertEquals(Kind.MY_MONEY, today.kind)
        assertEquals("اليوم", today.target)
        assertEquals("الشهر", Egyptian.parse("مصاريفي الشهر ده").target)
    }

    // ---- 9: a task is a thing to do ----

    @Test
    fun `the bare word task is still a task, so the command layer asks what it is`() {
        assertEquals(Kind.TASK, kindOf("مهمة"))
        assertEquals(Kind.TASK, kindOf("ضيف مهمة مراجعة"))
    }

    // ---- 3: the timer's own verbs ----

    @Test
    fun `the timer verbs reach the timer`() {
        assertEquals(Kind.TIMER_RESUME, kindOf("كمّل التايمر"))
        assertEquals(Kind.TIMER_RESUME, kindOf("كمل المؤقت"))
        assertEquals(Kind.TIMER_LEFT, kindOf("فاضل كام على المؤقت"))
        assertEquals(Kind.TIMER_LEFT, kindOf("فاضل كام في التايمر"))
        assertEquals(Kind.TIMER_CANCEL, kindOf("وقف المؤقت"))
        assertEquals(Kind.TIMER_CANCEL, kindOf("الغي التايمر"))
        assertEquals(Kind.TIMER, kindOf("تايمر 5 دقايق"))
    }

    // ---- 2: «كلم» inside «الكلام» is not a phone call ----

    @Test
    fun `a call by name is a call`() {
        assertEquals(Kind.CALL, kindOf("اتصل بماما"))
        assertEquals(Kind.CALL, kindOf("كلم روري"))
    }

    @Test
    fun `the word for talking is not the word for calling`() {
        assertNotEquals(Kind.CALL, kindOf("والكلام ده كله"))
        assertNotEquals(Kind.CALL, kindOf("الكلام كتير"))
    }
}
