package com.moaz.nabd

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The app as he will use it: a typed Egyptian command, and the result landing on the right screen. */
@RunWith(AndroidJUnit4::class)
class FlowTest {

    private val dev: UiDevice
        get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    private fun shot(name: String) {
        dev.takeScreenshot(File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, name))
    }

    private fun start() {
        dev.executeShellCommand("am start -W -f 0x10008000 -n com.moaz.nabd/.MainActivity")
        // The splash runs on a cold start; a warm one goes straight to the orb.
        if (dev.wait(Until.findObject(By.desc("splash-stage")), 6_000) != null) {
            dev.wait(Until.gone(By.desc("splash-stage")), 20_000)
        }
        Thread.sleep(1200)
        shot("diag_after_splash.png")
        dev.dumpWindowHierarchy(File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "diag_ui.xml"))
        assertNotNull("orb never appeared", dev.wait(Until.findObject(By.descStartsWith("orb")), 25_000))
        Thread.sleep(800)
    }

    /**
     * Types into the pill and sends. The field is not tapped first: setting the text through
     * the accessibility action needs no focus, so the keyboard never opens over the button.
     */
    private fun type(text: String) {
        assertNotNull("command pill missing", dev.wait(Until.findObject(By.desc("cmd-input")), 8000))
        for (attempt in 0 until 3) {
            dev.findObject(By.desc("cmd-input"))?.text = text
            Thread.sleep(600)
            dev.findObject(By.desc("cmd-send"))?.click()
            for (i in 0 until 15) {
                if (dev.findObject(By.descStartsWith("result:")) != null) return
                Thread.sleep(400)
            }
            if (attempt == 2) shot("fail_" + text.take(6) + ".png")
        }
    }

    @Test
    fun homeLooksLikeThePreview() {
        start()
        shot("app_home.png")
        // The idle line, or the honest one of a phone that never granted the microphone.
        val line = dev.findObject(By.desc("status:" + OrbState.IDLE.label))
            ?: dev.findObject(By.desc("status:" + ORB_MUTED_LABEL))
        assertNotNull("the home screen has no status line under the orb", line)
    }

    @Test
    fun typedExpenseLandsOnTheExpensesScreen() {
        start()
        type("دفعت 150 جنيه قهوة")
        val card = dev.wait(Until.findObject(By.descStartsWith("result:")), 10_000)
        assertNotNull("no result card after the command", card)
        shot("app_expense_result.png")
        Thread.sleep(400)
        dev.findObject(By.desc("dock:المصاريف")).click()
        val total = dev.wait(Until.findObject(By.desc("exp-total")), 8000)
        assertNotNull("expenses screen did not open", total)
        Thread.sleep(500)
        shot("app_expenses_after.png")
        assertTrue("the expense did not reach the list", total.text.isNotEmpty())
    }

    @Test
    fun typedReminderLandsOnTheAgenda() {
        start()
        type("فكرني بكرة الساعة 9 الصبح أجيب دوا")
        assertNotNull("no result card", dev.wait(Until.findObject(By.descStartsWith("result:")), 10_000))
        Thread.sleep(400)
        dev.findObject(By.desc("dock:الأجندة")).click()
        Thread.sleep(900)
        shot("app_agenda_after.png")
        assertNotNull("the reminder is not in the agenda", dev.wait(Until.findObject(By.desc("rem:أجيب دوا")), 6000))
    }

    @Test
    fun typedTimerShowsTheBanner() {
        start()
        type("تايمر 3 دقايق للشاي")
        assertNotNull("no result card", dev.wait(Until.findObject(By.descStartsWith("result:")), 10_000))
        val clock = dev.wait(Until.findObject(By.desc("timer-clock")), 8000)
        assertNotNull("the timer banner never appeared", clock)
        shot("app_timer_banner.png")
        assertTrue("the timer is not counting", clock.text.contains(":"))
    }

    /**
     * The money he says out loud, all the way to the row that is kept. «مية وخمسين ألف» has to be
     * recorded as 150000 — not 150, and not nothing. A wrong number here is his money written
     * down wrong, which is the one mistake an assistant cannot make quietly.
     */
    @Test
    fun aSpokenBigNumberIsRecordedAsItWasSaid() {
        start()
        type("دفعت مية وخمسين ألف جنيه عربية")
        val card = dev.wait(Until.findObject(By.descStartsWith("result:")), 10_000)
        assertNotNull("no result card after the command", card)
        shot("app_big_number.png")
        val detail = card!!.contentDescription.orEmpty()
        println("NABD-FLOW big number → $detail")
        assertTrue("«مية وخمسين ألف» was not read as 150000: $detail", detail.contains("150000"))
    }

    /**
     * A half sentence is a question, not a wrong action: «افتح» alone must come back asking what
     * to open, instead of opening whatever it guessed first.
     */
    @Test
    fun aHalfSentenceAsksWhatHeMeant() {
        start()
        type("افتح")
        val card = dev.wait(Until.findObject(By.descStartsWith("result:")), 10_000)
        assertNotNull("no result card after the half sentence", card)
        shot("app_half_sentence.png")
        val detail = card!!.contentDescription.orEmpty()
        println("NABD-FLOW half sentence → $detail")
        assertTrue("«افتح» did not come back as a question: $detail", detail.contains("أفتح إيه"))
    }
}
