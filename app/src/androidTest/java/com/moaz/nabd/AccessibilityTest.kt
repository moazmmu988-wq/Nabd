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

/**
 * The screen controller on a real device: the service is bound, it reads what is on the screen,
 * and one step actually lands. The tap is aimed at نَبْض's own dock, so the proof is visible:
 * the app switches to المصاريف only if the tap really hit it.
 */
@RunWith(AndroidJUnit4::class)
class AccessibilityTest {

    private val dev: UiDevice
        get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    private fun files(): File = InstrumentationRegistry.getInstrumentation().targetContext.filesDir

    private fun shot(name: String) {
        dev.takeScreenshot(File(files(), name))
    }

    @Test
    fun theServiceReadsTheScreenAndTapsOnce() {
        dev.executeShellCommand(
            "settings put secure enabled_accessibility_services " +
                "com.moaz.nabd/com.moaz.nabd.NabdAccessibility"
        )
        dev.executeShellCommand("settings put secure accessibility_enabled 1")

        dev.executeShellCommand("am start -W -f 0x10008000 -n com.moaz.nabd/.MainActivity")
        if (dev.wait(Until.findObject(By.desc("splash-stage")), 6_000) != null) {
            dev.wait(Until.gone(By.desc("splash-stage")), 20_000)
        }
        assertNotNull("the app never came up", dev.wait(Until.findObject(By.desc("orb")), 25_000))
        Thread.sleep(800)

        var connected = false
        for (i in 0 until 20) {
            if (NabdAccessibility.connected()) { connected = true; break }
            Thread.sleep(500)
        }
        assertTrue("the accessibility service never bound", connected)

        val items = NabdAccessibility.readScreenBlocking()
        File(files(), "a11y_screen.txt").writeText(
            items.joinToString("\n") { "${it.text} | ${it.desc} | ${it.bounds} | click=${it.clickable}" }
        )
        assertTrue("nothing was read from the screen", items.isNotEmpty())
        shot("a11y_screen.png")

        val (ok, msg) = NabdAccessibility.tapBlocking("المصاريف")
        File(files(), "a11y_tap.txt").writeText("ok=$ok msg=$msg")
        assertTrue("the tap did not land: $msg", ok)
        assertNotNull(
            "the app did not switch to the expenses screen, so the tap missed",
            dev.wait(Until.findObject(By.desc("exp-total")), 10_000)
        )
        shot("a11y_tapped.png")

        val (sok, smsg) = NabdAccessibility.scrollBlocking(true)
        File(files(), "a11y_scroll.txt").writeText("ok=$sok msg=$smsg")

        val (bok, bmsg) = NabdAccessibility.backBlocking()
        File(files(), "a11y_back.txt").writeText("ok=$bok msg=$bmsg")
    }
}
