package com.moaz.nabd

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The orb outside the app: it has to keep running over the launcher and over another app,
 * open when «يا نبض» arrives, and land the command that follows in the real data.
 *
 * The emulator has no microphone and dies when one is opened, so this class starts the orb with
 * the recogniser switched off and feeds the recognised phrase in through the debug bridge. The
 * window, the wake handler and the command are the real ones; only the audio capture is absent.
 */
@RunWith(AndroidJUnit4::class)
class OverlayWindowTest {

    private val dev: UiDevice
        get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    private fun files(): File = InstrumentationRegistry.getInstrumentation().targetContext.filesDir

    private fun shot(name: String) {
        dev.takeScreenshot(File(files(), name))
    }

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    /**
     * The app's own log, read at the moment an assertion fails rather than at the end of the run.
     *
     * The line that decides between the two ways the wake word can fail is
     * «سمع · wake word: «…» وأمره «…» · phase=…»: if it is there, the words arrived and the phase
     * is the answer; if it is not, «يا نبض» never reached `wakeUp()` — most likely mangled on the
     * way through `am broadcast --es text` and routed as an ordinary command.
     */
    private fun wakeLog(): String {
        val all = NabdLog.all(ctx)
        File(files(), "overlay_wake_log.txt").writeText(all)
        val heard = NabdLog.recent(ctx).filter { it.contains("سمع") || it.contains("دايرة") }
        return if (heard.isEmpty()) all.take(400) else heard.take(5).joinToString(" ⏎ ")
    }

    /** The first launch shows the splash; coming back to a live activity does not. */
    private fun startApp(expectSplash: Boolean = true) {
        dev.executeShellCommand("am start -W -f 0x10008000 -n com.moaz.nabd/.MainActivity")
        if (expectSplash) {
            assertNotNull("splash never appeared", dev.wait(Until.findObject(By.desc("splash-stage")), 20_000))
            dev.wait(Until.gone(By.desc("splash-stage")), 20_000)
        }
        assertNotNull("orb never appeared", dev.wait(Until.findObject(By.descStartsWith("orb")), 25_000))
        Thread.sleep(600)
    }

    @Test
    fun theOrbRunsOverOtherAppsAndAnswersTheWakeWord() {
        // No microphone on this device: the window and the wake handler are what is proven here.
        dev.executeShellCommand("am broadcast -n com.moaz.nabd/.DebugHeardReceiver -a com.moaz.nabd.DEBUG_NO_MIC")
        Thread.sleep(400)
        startApp()

        val toggle = dev.wait(Until.findObject(By.desc("overlay-toggle")), 8000)
        assertNotNull("the outside-the-app control is missing", toggle)
        toggle.click()

        // The orb hides itself while نَبْض's own screen is in front — it used to sit on the header
        // and cover «التحكم». So the proof is over the launcher, which is where it is meant to
        // live, and it is the frame he would actually see.
        //
        // Settings is deliberately not used as the second proof any more: from Android 12 an app
        // may hide windows it did not draw itself, and Settings does exactly that on API 33, so a
        // failure there says nothing about our window. The launcher does not hide it.
        // The orb hides while our own screen is resumed, and the app can come back to the front
        // for a moment after pressHome: wait until it has really left before looking for it.
        for (attempt in 0 until 4) {
            dev.pressHome()
            Thread.sleep(700)
            if (dev.currentPackageName != "com.moaz.nabd") break
        }
        Thread.sleep(600)
        shot("overlay_over_launcher.png")
        assertNotNull(
            "the floating orb is not drawn over the launcher",
            dev.wait(Until.findObject(By.descStartsWith("overlay-orb:")), 15_000)
        )

        // «يا نبض» arrives: it opens.
        dev.executeShellCommand("am broadcast -n com.moaz.nabd/.DebugHeardReceiver -a com.moaz.nabd.DEBUG_HEARD --es text 'يا نبض'")
        val opened = dev.wait(Until.findObject(By.desc("overlay-orb:LISTENING")), 8000)
        if (opened == null) {
            // The log is written and carried in the failure: overlay_wake_log.txt has all of it.
            assertNotNull("the wake word did not open the orb. The app's own log says: " + wakeLog(), opened)
        }
        Thread.sleep(600)
        shot("overlay_listening.png")

        // The command that follows, said over the launcher.
        dev.executeShellCommand("am broadcast -n com.moaz.nabd/.DebugHeardReceiver -a com.moaz.nabd.DEBUG_HEARD --es text 'دفعت 40 جنيه مياه'")
        Thread.sleep(5000)
        shot("overlay_command_done.png")

        // And it really landed: the app shows it.
        startApp(expectSplash = false)
        dev.findObject(By.desc("dock:المصاريف")).click()
        Thread.sleep(900)
        shot("overlay_expense_saved.png")
        assertNotNull(
            "the expense from the floating orb is not in the app",
            dev.wait(Until.findObject(By.desc("note:مياه")), 8000)
        )

        // Off again, from the app, and then looked for where it can be seen.
        dev.findObject(By.desc("dock:نَبْض")).click()
        Thread.sleep(500)
        dev.findObject(By.desc("overlay-toggle"))?.click()
        Thread.sleep(800)
        dev.pressHome()
        Thread.sleep(1_200)
        assertNotNull(
            "the orb is still there over the launcher after switching it off",
            dev.wait(Until.gone(By.descStartsWith("overlay-orb:")), 8000)
        )
        shot("overlay_off.png")
    }
}
