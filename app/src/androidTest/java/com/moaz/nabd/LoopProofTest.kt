package com.moaz.nabd

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.FixMethodOrder
import org.junit.Test
import org.junit.runners.MethodSorters
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot

/**
 * The two things he reports most, measured instead of argued about:
 *
 * 1. **The loop.** A command finishes, the check mark shows, and the orb goes back to listening
 *    on its own. How long that takes is a number, printed here and written to the phone so the CI
 *    artifact carries it: not "it came back", but "it came back in 41 ms".
 * 2. **The tap.** The cursor travels to a real element and the tap lands on that element's own
 *    centre — not the middle of the screen, which is what it used to do when it could not find
 *    the thing. The element's bounds, the point the cursor stood on, and the distance from the
 *    screen's centre are all written down.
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

    @After
    fun putTheVoiceBack() {
        // The loop is measured with the voice off; the phone must be left the way it was found.
        VoicePrefs.set(ctx, true)
    }

    /**
     * Waits for the floating orb to be in exactly this state and says how long it took. Polled
     * tightly: a 400 ms wait would swallow the very delay this is measuring.
     */
    private fun waitOrbState(state: String, timeoutMs: Long): Long? {
        val started = System.currentTimeMillis()
        while (System.currentTimeMillis() - started < timeoutMs) {
            if (dev.findObject(By.desc("overlay-orb:$state")) != null) {
                return System.currentTimeMillis() - started
            }
            Thread.sleep(25)
        }
        return null
    }

    /**
     * Leaves نَبْض's own screen for the launcher, and waits until it has really left.
     *
     * The floating orb hides itself while our own activity is resumed, and the app can come back
     * to the front for a moment after `pressHome()` — the app's own log showed «الدوارة ظاهرة
     * (resumed=0)» and «الدوارة اتخفت: تطبيقنا في المقدمة (resumed=1)» in the same second, and
     * that is why the orb was never on screen to be seen in the next state.
     */
    private fun leaveTheApp() {
        for (attempt in 0 until 4) {
            dev.pressHome()
            Thread.sleep(700)
            if (dev.currentPackageName != "com.moaz.nabd") return
        }
    }

    private fun inject(text: String) {
        dev.executeShellCommand(
            "am broadcast -a com.moaz.nabd.DEBUG_HEARD --es text \"$text\" -n com.moaz.nabd/.DebugHeardReceiver"
        )
    }

    /**
     * Brings نَبْض to the front without ever force-stopping it.
     *
     * The instrumentation runner lives inside the app's own process, so `am force-stop` kills the
     * test before its first assertion and Android reports it as "Process crashed" — which is what
     * happened here: no stack, no FATAL EXCEPTION, and a clean logcat. A plain start with
     * CLEAR_TASK is enough to get a fresh activity, and it is what the other classes do.
     */
    private fun startApp() {
        dev.pressHome()
        Thread.sleep(500)
        dev.executeShellCommand("am start -W -f 0x10008000 -n com.moaz.nabd/.MainActivity")
        assertNotNull("the app never came up", dev.wait(Until.findObject(By.descStartsWith("orb")), 25_000))
        Thread.sleep(800)
    }

    @Test
    fun a_theLoopComesBackAfterACommand() {
        // No voice in the test: the turn must come back on the command alone, not on audio.
        VoicePrefs.set(ctx, false)
        NabdLog.clear(ctx)

        startApp()
        // The emulator's microphone kills the device, so the recogniser is held off — after the
        // app is up, because the switch lives in the process and a force-stop would reset it.
        // What is proven here is the loop: command in, answer out, back to listening, next
        // command in.
        dev.executeShellCommand("am broadcast -n com.moaz.nabd/.DebugHeardReceiver -a com.moaz.nabd.DEBUG_NO_MIC")
        Thread.sleep(400)

        val toggle = dev.wait(Until.findObject(By.desc("overlay-toggle")), 8_000)
        assertNotNull("the outside-the-app control is missing", toggle)
        toggle.click()
        // The floating orb hides itself while نَبْض's own screen is in front — it used to sit on
        // the header and cover «التحكم» — so the test leaves the app the way he would, and the
        // orb is looked for over the launcher, which is where it is really meant to live.
        leaveTheApp()
        assertNotNull(
            "the floating orb never appeared over the launcher",
            dev.wait(Until.findObject(By.desc("overlay-orb:IDLE")), 20_000)
        )
        shot("loop_1_idle.png")

        // 1) the wake word opens the microphone. Said twice, a second apart: the recogniser
        // re-arms between sessions, and a single injected phrase can land in the gap.
        inject("يا نبض")
        var listening = waitOrbState("LISTENING", 4_000)
        if (listening == null) {
            Thread.sleep(600)
            inject("يا نبض")
            listening = waitOrbState("LISTENING", 6_000)
        }
        if (listening == null) {
            // Whatever the reason, it is in the app's own log: put it in the failure.
            note("loop_1_wake_log.txt", NabdLog.all(ctx))
            val tail = NabdLog.recent(ctx).take(6).joinToString(" ⏎ ")
            assertNotNull(
                "the orb never went to listening after the wake word. The app's own log says: $tail",
                listening
            )
        }
        shot("loop_2_listening.png")

        // 2) a command that needs no network: it lands, the check mark shows
        val commandStarted = System.currentTimeMillis()
        inject("دفعت خمسين جنيه قهوة")
        val toSuccess = waitOrbState("SUCCESS", 10_000)
        val successMs = System.currentTimeMillis() - commandStarted
        shot("loop_3_success.png")
        if (toSuccess == null) {
            // Read at the failure, not at the end: this is the line that says whether the command
            // was heard, which phase it landed in, and what the brain made of it.
            note("loop_3_command_log.txt", NabdLog.all(ctx))
            val said = NabdLog.recent(ctx).filter { it.contains("سمع") || it.contains("تم") || it.contains("دايرة") }
            assertNotNull(
                "the command never reached the success state. The app's own log says: " +
                    (if (said.isEmpty()) NabdLog.all(ctx).take(400) else said.take(5).joinToString(" ⏎ ")),
                toSuccess
            )
        }

        // 3) the part that was broken: it must come back to listening on its own
        val backAt = System.currentTimeMillis()
        val back = waitOrbState("IDLE", 8_000)
        val backMs = System.currentTimeMillis() - backAt
        shot("loop_4_back.png")
        assertNotNull("the orb stayed on the check mark and never went back to listening", back)

        // 4) and the loop is alive: the next wake word works too
        val nextAt = System.currentTimeMillis()
        inject("يا نبض")
        val next = waitOrbState("LISTENING", 8_000)
        val nextMs = System.currentTimeMillis() - nextAt
        shot("loop_5_second_listening.png")
        assertNotNull("the loop did not pick up the next command", next)

        val timing = buildString {
            appendLine("command_to_success_ms=$successMs")
            appendLine("success_to_listening_ms=$backMs")
            appendLine("listening_again_ms=$nextMs")
        }
        note("loop_timing.txt", timing)
        note("loop_log.txt", NabdLog.all(ctx))
        println("NABD-LOOP " + timing.trim().replace("\n", " "))

        // A turn that comes back must come back promptly: with the voice off there is nothing to
        // wait for, so anything over a second and a half means something is holding the mic shut.
        assertTrue("the orb took ${backMs}ms to come back to listening after the answer", backMs <= 1_500)

        dev.executeShellCommand("am broadcast -n com.moaz.nabd/.OverlayStopReceiver -a com.moaz.nabd.OVERLAY_STOP")
    }

    /**
     * The cursor, end to end through the command he actually says: «دوس على المصاريف».
     *
     * Nothing here calls the tap path directly. The words go in where a recognition result
     * arrives, the brain decides they are a press, the accessibility service finds the dock item,
     * the cursor travels to it, and the press lands. The proof is the app switching to المصاريف
     * — and the point it pressed, read back from its own log line, against the element's centre,
     * its bounds, and the middle of the screen it must never be.
     *
     * The direct-call version of this is the overlay owner's; this one is his sentence.
     */
    @Test
    fun b_aSpokenTapLandsWhereTheCursorStood() {
        // The answer is not spoken here, so the turn comes back the moment the press is done and
        // the timing belongs to the tap, not to the voice.
        VoicePrefs.set(ctx, false)
        dev.executeShellCommand(
            "settings put secure enabled_accessibility_services " +
                "com.moaz.nabd/com.moaz.nabd.NabdAccessibility"
        )
        dev.executeShellCommand("settings put secure accessibility_enabled 1")
        startApp()
        // Sent after the app is up, inside the process that runs the service: the switch is a
        // static, so a force-stop after it would reset it and the recogniser would open the
        // emulator's microphone, which is what takes the device down.
        dev.executeShellCommand("am broadcast -n com.moaz.nabd/.DebugHeardReceiver -a com.moaz.nabd.DEBUG_NO_MIC")
        Thread.sleep(400)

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
        val screenW = dev.displayWidth
        val screenH = dev.displayHeight
        note(
            "cursor_target.txt",
            "element=المصاريف bounds=${b.left},${b.top},${b.right},${b.bottom} centre=$wantX,$wantY " +
                "screen=$screenW,$screenH"
        )
        shot("cursor_1_before.png")

        // The circle has to be running to hear him. It hides behind our own screen now, which is
        // why nothing below looks for it on screen: the words are injected where the recogniser
        // would put them.
        val toggle = dev.wait(Until.findObject(By.desc("overlay-toggle")), 8_000)
        assertNotNull("the outside-the-app control is missing", toggle)
        toggle.click()
        Thread.sleep(1_200)
        inject("يا نبض")
        Thread.sleep(900)

        // A thing that is not on the screen: it must say so and press nothing. The old cursor
        // pressed the middle of the screen when it could not find what it was aiming at.
        NabdLog.clear(ctx)
        inject("دوس على كلمة مش موجودة خالص")
        val searched = waitLog("بحث", 20_000)
        val missTaps = NabdLog.recent(ctx).filter { it.contains("لمسة") && it.contains("عند") }
        note("cursor_miss.txt", "searched=$searched taps=${missTaps.size} log=" + NabdLog.all(ctx).replace("\n", " | "))
        assertTrue("it never even looked for the target", searched)
        assertTrue("it pressed somewhere anyway when it could not find the target: $missTaps", missTaps.isEmpty())
        shot("cursor_2_miss.png")
        waitLog("رجعت أسمع", 30_000)

        // The press he actually says.
        NabdLog.clear(ctx)
        inject("دوس على المصاريف")
        val landed = dev.wait(Until.findObject(By.desc("exp-total")), 20_000) != null
        Thread.sleep(450)
        shot("cursor_3_landed.png")

        val line = NabdLog.recent(ctx).firstOrNull { it.contains("لمسة") && it.contains("عند") }.orEmpty()
        val at = Regex("عند\\s*(-?\\d+)\\s*,\\s*(-?\\d+)").find(line)
        assertNotNull("the press did not say where it landed: «$line»", at)
        val tapX = at!!.groupValues[1].toInt()
        val tapY = at.groupValues[2].toInt()
        val fromCentre = hypot((tapX - screenW / 2.0), (tapY - screenH / 2.0))
        val numbers = buildString {
            appendLine("element_centre=$wantX,$wantY")
            appendLine("tap=$tapX,$tapY")
            appendLine("delta=${abs(tapX - wantX)},${abs(tapY - wantY)}")
            appendLine("screen_centre=${screenW / 2},${screenH / 2}")
            appendLine("distance_from_screen_centre=$fromCentre")
            appendLine("inside_element=" + (tapX in b.left..b.right && tapY in b.top..b.bottom))
        }
        note("cursor_numbers.txt", numbers)
        println("NABD-CURSOR " + numbers.trim().replace("\n", " "))

        assertTrue("the spoken press did not land: the app never switched to المصاريف", landed)
        assertTrue(
            "the cursor was aimed somewhere other than the element's centre: tap=$tapX,$tapY want=$wantX,$wantY",
            abs(tapX - wantX) <= 2 && abs(tapY - wantY) <= 2
        )
        assertTrue(
            "the press landed outside the element's own bounds: tap=$tapX,$tapY bounds=${b.left},${b.top},${b.right},${b.bottom}",
            tapX in b.left..b.right && tapY in b.top..b.bottom
        )
        assertTrue(
            "the press landed on the centre of the screen, which is the fallback this test exists to stop: $tapX,$tapY",
            fromCentre > 40.0
        )

        dev.executeShellCommand("am broadcast -n com.moaz.nabd/.OverlayStopReceiver -a com.moaz.nabd.OVERLAY_STOP")
    }

    /** Two sentences sent in one breath: one shell call, nothing between them. */
    private fun burst(first: String, second: String) {
        dev.executeShellCommand(
            "am broadcast -a com.moaz.nabd.DEBUG_HEARD --es text \"$first\" -n com.moaz.nabd/.DebugHeardReceiver; " +
                "am broadcast -a com.moaz.nabd.DEBUG_HEARD --es text \"$second\" -n com.moaz.nabd/.DebugHeardReceiver"
        )
    }

    /** True when some log line contains every one of these parts. */
    private fun logHas(vararg parts: String): Boolean =
        NabdLog.recent(ctx).any { line -> parts.all { line.contains(it) } }

    private fun logCount(part: String): Int = NabdLog.recent(ctx).count { it.contains(part) }

    /** Waits until a log line contains all these parts. */
    private fun waitLogParts(timeoutMs: Long, vararg parts: String): Boolean {
        val started = System.currentTimeMillis()
        while (System.currentTimeMillis() - started < timeoutMs) {
            if (logHas(*parts)) return true
            Thread.sleep(100)
        }
        return false
    }

    /** Waits for a line with this marker to appear in the on-phone log. */
    private fun waitLog(marker: String, timeoutMs: Long): Boolean {
        val started = System.currentTimeMillis()
        while (System.currentTimeMillis() - started < timeoutMs) {
            if (NabdLog.recent(ctx).any { it.contains(marker) }) return true
            Thread.sleep(100)
        }
        return false
    }

    /**
     * Two sentences in one breath, which is the worst thing he reported tonight: both were
     * swallowed, and the orb then sat on «مش سامعك دلوقتي» until he tapped it.
     *
     * What this proves: the second is queued rather than dropped, the queued one runs, both are
     * answered, the orb ends the burst listening, and the next «يا نبض» still opens it — which is
     * what he does in real use, and what catches a burst that leaves it deaf.
     *
     * The queue fix is on `burst-queue` (b90a5ac) and lands in the next published build; on a
     * build without it this test fails on purpose, and the failure names the sentence that was
     * lost.
     */
    @Test
    fun c_aBurstOfTwoCommandsIsBothAnsweredAndTheOrbEndsListening() {
        VoicePrefs.set(ctx, false)
        NabdLog.clear(ctx)
        startApp()
        // After the app is up, in the process that runs the service: the flag is a static.
        dev.executeShellCommand("am broadcast -n com.moaz.nabd/.DebugHeardReceiver -a com.moaz.nabd.DEBUG_NO_MIC")
        Thread.sleep(400)

        val toggle = dev.wait(Until.findObject(By.desc("overlay-toggle")), 8_000)
        assertNotNull("the outside-the-app control is missing", toggle)
        toggle.click()
        leaveTheApp()
        assertNotNull(
            "the floating orb never appeared over the launcher",
            dev.wait(Until.findObject(By.desc("overlay-orb:IDLE")), 20_000)
        )

        inject("يا نبض")
        assertNotNull("the wake word did not open the orb", waitOrbState("LISTENING", 8_000))

        // Both sentences, one shell call, nothing between them.
        burst("البطارية كام", "الصوت كام")
        shot("loop_burst_1_sent.png")

        assertTrue(
            "the second sentence was dropped instead of queued: no «السطر» line for «الصوت كام»",
            waitLogParts(5_000, "السطر", "الصوت كام")
        )
        assertTrue(
            "the queued sentence never ran: no «بنفّذ اللي في السطر» line for «الصوت كام»",
            waitLogParts(25_000, "بنفّذ", "السطر", "الصوت كام")
        )
        assertTrue(
            "the first sentence was never answered",
            waitLogParts(25_000, "تم", "البطارية كام")
        )
        assertTrue(
            "the second sentence was never answered",
            waitLogParts(25_000, "تم", "الصوت كام")
        )

        val settled = waitOrbState("IDLE", 25_000)
        shot("loop_burst_2_settled.png")
        note("loop_burst_log.txt", NabdLog.all(ctx))
        println("NABD-BURST settled_ms=$settled mic_opens=" + logCount("فتح المايك"))

        assertNotNull("the orb never came back to listening after the burst", settled)

        for (phrase in listOf("مش سامعك دلوقتي", "الأمر طول", "كلام جه والدايرة مش شغالة")) {
            assertTrue("the burst left «$phrase» in the log", !logHas(phrase))
        }
        val micOpens = logCount("فتح المايك")
        assertTrue("the microphone was opened $micOpens times in one burst", micOpens < 10)

        // The strongest form: if the burst left it deaf, this is where it shows.
        inject("يا نبض")
        assertNotNull(
            "the orb did not answer the next «يا نبض» after the burst, so the burst left it deaf",
            waitOrbState("LISTENING", 8_000)
        )
        shot("loop_burst_3_next_wake.png")

        dev.executeShellCommand("am broadcast -n com.moaz.nabd/.OverlayStopReceiver -a com.moaz.nabd.OVERLAY_STOP")
    }
}
