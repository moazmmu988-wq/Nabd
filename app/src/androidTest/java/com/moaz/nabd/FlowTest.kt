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
        assertNotNull("splash never appeared", dev.wait(Until.findObject(By.desc("splash-stage")), 20_000))
        dev.wait(Until.gone(By.desc("splash-stage")), 20_000)
        Thread.sleep(1200)
        shot("diag_after_splash.png")
        dev.dumpWindowHierarchy(File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, "diag_ui.xml"))
        assertNotNull("orb never appeared", dev.wait(Until.findObject(By.desc("orb")), 25_000))
        Thread.sleep(800)
    }

    /**
     * Types into the pill and sends. The keyboard covers the send button, so it is dismissed
     * with ESC first; the whole gesture is retried because a Compose text field can swallow
     * the very first setText while it is still taking focus.
     */
    private fun type(text: String) {
        val field = dev.wait(Until.findObject(By.desc("cmd-input")), 8000)
        assertNotNull("command pill missing", field)
        field.click()
        Thread.sleep(500)
        for (attempt in 0 until 4) {
            dev.findObject(By.desc("cmd-input"))?.text = text
            Thread.sleep(600)
            dev.executeShellCommand("input keyevent 111")
            Thread.sleep(350)
            dev.findObject(By.desc("cmd-send"))?.click()
            for (i in 0 until 15) {
                if (dev.findObject(By.descStartsWith("result:")) != null) return
                Thread.sleep(400)
            }
            shot("fail_attempt_${attempt}_${text.take(6)}.png")
        }
    }

    @Test
    fun homeLooksLikeThePreview() {
        start()
        shot("app_home.png")
        assertNotNull("KPI row missing", dev.findObject(By.desc("status:" + OrbState.IDLE.label)))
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
        Thread.sleep(700)
        shot("app_expenses_after.png")
        val total = dev.findObject(By.desc("exp-total"))
        assertNotNull("expenses screen did not open", total)
        assertTrue("the expense did not reach the list", total.text.isNotEmpty())
    }

    @Test
    fun typedReminderLandsOnTheAgenda() {
        start()
        type("فكرني بكرة الساعة 9 الصبح أجيب دوا")
        assertNotNull("no result card", dev.wait(Until.findObject(By.descStartsWith("result:")), 10_000))
        Thread.sleep(400)
        dev.findObject(By.desc("dock:الأجندة")).click()
        Thread.sleep(700)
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
}
