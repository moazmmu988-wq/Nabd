package com.moaz.nabd

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters
import org.junit.runner.RunWith
import java.io.File

/**
 * The proof main asked for, on the emulator, photographed step by step:
 *
 * 1. the loop — a command finishes, the check mark shows, the orb goes back to listening, and the
 *    next command is picked up. Not described: photographed, with the orb's own state in each shot.
 * 2. the cursor — the ring travels to a real element and the tap lands on it, with the element's
 *    bounds and the tap coordinates written down so they can be compared.
 *
 * What this cannot prove: the microphone. The emulator has no mic, so the recognised text is fed
 * in through the debug receiver, exactly where a real recognition result would arrive.
 */
@RunWith(AndroidJUnit4::class)
@FixMethodOrder(MethodSorters.NAME_ASCENDING)
class LoopProofTest {

    private val dev: UiDevice
        get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    private val ctx get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun files(): File = ctx.filesDir

    private fun shot(name: String) {
        dev.takeScreenshot(File(files(), name))
    }

    private fun note(name: String, text: String) {
        File(files(), name).writeText(text)
    }

    /** Waits for the floating orb to be in exactly this state, and says how long it took. */
    private fun waitOrbState(state: String, timeoutMs: Long): Boolean {
        val started = System.currentTimeMillis()
        while (System.currentTimeMillis() - started < timeoutMs) {
            if (dev.wait(Until.hasObject(By.desc("overlay-orb:$state")), 400)) {
                return true
            }
        }
        return false
    }

    private fun inject(text: String) {
        dev.executeShellCommand(
            "am broadcast -a com.moaz.nabd.DEBUG_HEARD --es text \"$text\" -n com.moaz.nabd/.DebugHeardReceiver"
        )
    }

    @Test
    fun a_theLoopComesBackAfterACommand() {
        // No voice in the test: the turn must come back on the command alone, not on audio.
        VoicePrefs.set(ctx, false)
        NabdLog.clear(ctx)

        // The emulator's microphone kills the device, so the recogniser is held off. What is
        // proven here is the loop: command in, answer out, back to listening, next command in.
        dev.executeShellCommand("am broadcast -n com.moaz.nabd/.DebugHeardReceiver -a com.moaz.nabd.DEBUG_NO_MIC")
        Thread.sleep(300)
        dev.executeShellCommand("am force-stop com.moaz.nabd")
        Thread.sleep(800)
        dev.executeShellCommand("am start -W -f 0x10008000 -n com.moaz.nabd/.MainActivity")
        assertNotNull("the app never came up", dev.wait(Until.findObject(By.descStartsWith("orb")), 25_000))
        Thread.sleep(800)
        val toggle = dev.wait(Until.findObject(By.desc("overlay-toggle")), 8_000)
        assertNotNull("the outside-the-app control is missing", toggle)
        toggle.click()
        // The floating orb hides itself while نَبْض's own screen is in front - the app already
        // draws its own orb there - so leaving the app is what makes the floating one appear.
        Thread.sleep(1200)
        dev.pressHome()
        Thread.sleep(1500)
        assertNotNull(
            "the floating orb never appeared",
            dev.wait(Until.findObject(By.desc("overlay-orb:IDLE")), 20_000)
        )
        shot("loop_1_idle.png")

        // 1) the wake word opens the microphone
        inject("يا نبض")
        val listening = waitOrbState("LISTENING", 8_000)
        shot("loop_2_listening.png")
        assertTrue("the orb never went to listening after the wake word", listening)

        // 2) a command that needs no network: it lands, the check mark shows
        inject("دفعت خمسين جنيه قهوة")
        val success = waitOrbState("SUCCESS", 10_000)
        shot("loop_3_success.png")
        assertTrue("the command never reached the success state", success)

        // 3) the part that was broken: it must come back to listening on its own
        val backAt = System.currentTimeMillis()
        val back = waitOrbState("IDLE", 8_000)
        val tookMs = System.currentTimeMillis() - backAt
        shot("loop_4_back.png")
        note("loop_timing.txt", "back_to_listening_ms=$tookMs")
        assertTrue("the orb stayed on the check mark and never went back to listening", back)

        // 4) and the loop is alive: the next wake word works too
        inject("يا نبض")
        val second = waitOrbState("LISTENING", 8_000)
        shot("loop_5_second_listening.png")
        assertTrue("the loop did not pick up the next command", second)

        note("loop_log.txt", NabdLog.all(ctx))
        dev.executeShellCommand("am broadcast -n com.moaz.nabd/.OverlayStopReceiver -a com.moaz.nabd.OVERLAY_STOP")
    }

    @Test
    fun b_theCursorGoesToTheElementAndTheTapLands() {
        dev.executeShellCommand(
            "settings put secure enabled_accessibility_services " +
                "com.moaz.nabd/com.moaz.nabd.NabdAccessibility"
        )
        dev.executeShellCommand("settings put secure accessibility_enabled 1")
        dev.executeShellCommand("am force-stop com.moaz.nabd")
        Thread.sleep(800)
        dev.executeShellCommand("am start -W -f 0x10008000 -n com.moaz.nabd/.MainActivity")
        assertNotNull("the app never came up", dev.wait(Until.findObject(By.descStartsWith("orb")), 25_000))

        var bound = false
        for (i in 0 until 30) {
            if (NabdAccessibility.connected()) { bound = true; break }
            Thread.sleep(500)
        }
        assertNotNull("the dock never appeared", dev.wait(Until.findObject(By.desc("dock:المصاريف")), 10_000))
        if (!bound) {
            note("cursor_proof.txt", "the emulator did not bind the screen service: the cursor path is unproven here")
            org.junit.Assume.assumeTrue("the emulator did not bind the screen service", false)
        }

        // The element and its bounds, from the screen itself.
        val items = NabdAccessibility.readScreenBlocking()
        val target = items.firstOrNull { it.text.trim() == "المصاريف" }
        assertNotNull("«المصاريف» was not on the screen to aim at", target)
        val b = target!!.bounds
        val wantX = (b.left + b.right) / 2
        val wantY = (b.top + b.bottom) / 2
        note("cursor_target.txt", "element=المصاريف bounds=${b.left},${b.top},${b.right},${b.bottom} centre=$wantX,$wantY")
        shot("cursor_1_before.png")

        NabdLog.clear(ctx)
        val (ok, msg) = NabdAccessibility.tapBlocking("المصاريف")
        Thread.sleep(450)
        shot("cursor_2_travelling.png")
        Thread.sleep(500)
        shot("cursor_3_on_target.png")
        note("cursor_result.txt", "ok=$ok msg=$msg")

        // The tap must land: the app switches to the expenses screen only if it did.
        val landed = dev.wait(Until.findObject(By.desc("exp-total")), 8_000) != null
        shot("cursor_4_landed.png")

        // And the coordinates written by the action must be the element's own centre.
        val line = NabdLog.recent(ctx).firstOrNull { it.contains("لمسة") }.orEmpty()
        note("cursor_log.txt", line)

        assertTrue("the tap did not land on the element: $msg", landed)
        assertTrue("the cursor was aimed somewhere other than the element: $line", line.contains("$wantX") && line.contains("$wantY"))
    }
}
