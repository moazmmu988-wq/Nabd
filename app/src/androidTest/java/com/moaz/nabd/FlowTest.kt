package com.moaz.nabd

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The app as he will see it: splash, orb, a real exchange, and the reply on screen. */
@RunWith(AndroidJUnit4::class)
class FlowTest {

    private val dev: UiDevice
        get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    private fun shot(name: String) {
        dev.takeScreenshot(File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, name))
    }

    private fun startApp(extra: String = "") {
        dev.executeShellCommand("am start -W -f 0x10008000 -n com.moaz.nabd/.MainActivity $extra")
    }

    @Test
    fun firstRunIsTheOrbNotAKeyForm() {
        startApp()
        assertNotNull("splash never appeared", dev.wait(Until.findObject(By.desc("splash-stage")), 8000))
        val orb = dev.wait(Until.findObject(By.desc("orb")), 20_000)
        assertNotNull("orb never appeared", orb)
        Thread.sleep(800)
        shot("app_1_home.png")
        assertNull("a key form is on screen; he asked for none", dev.findObject(By.clazz("android.widget.EditText")))
    }

    @Test
    fun micPathStartsAndStops() {
        dev.executeShellCommand("pm grant com.moaz.nabd android.permission.RECORD_AUDIO")
        startApp()
        val orb = dev.wait(Until.findObject(By.desc("orb")), 20_000)
        assertNotNull("orb never appeared", orb)
        Thread.sleep(600)
        orb.click()
        val listening = dev.wait(Until.findObject(By.desc("status:بسمعك… اضغط تاني لما تخلص")), 6000)
        assertNotNull("the orb did not enter listening", listening)
        shot("app_2_listening_mic.png")
        Thread.sleep(1200)
        dev.findObject(By.desc("orb")).click()
        // Silence from the emulator mic: the app must come back with a clear message, not hang.
        val back = dev.wait(Until.findObject(By.descStartsWith("status:")), 15_000)
        assertNotNull(back)
        Thread.sleep(600)
        shot("app_3_after_silence.png")
        assertNull("the orb is stuck in thinking", dev.findObject(By.desc("status:بفكر…")))
    }

    /** A real recorded sentence through the real pipeline: Gemini answers, the reply lands on screen. */
    @Test
    fun voiceExchangeEndToEnd() {
        val instr = InstrumentationRegistry.getInstrumentation()
        val wav = File(instr.targetContext.filesDir, "voice_in.wav")
        instr.context.assets.open("voice_test.wav").use { input ->
            wav.outputStream().use { out -> input.copyTo(out) }
        }
        startApp("--es audioFile ${wav.absolutePath}")
        assertNotNull("orb never appeared", dev.wait(Until.findObject(By.desc("orb")), 20_000))
        Thread.sleep(600)
        dev.findObject(By.desc("orb")).click()
        assertNotNull(
            "did not start listening",
            dev.wait(Until.findObject(By.desc("status:بسمعك… اضغط تاني لما تخلص")), 6000)
        )
        shot("app_4_listening.png")
        dev.findObject(By.desc("orb")).click()
        assertNotNull("did not start thinking", dev.wait(Until.findObject(By.desc("status:بفكر…")), 6000))
        shot("app_5_thinking.png")

        // Wait for the card to leave the idle hint.
        val deadline = System.currentTimeMillis() + 90_000
        var text = ""
        while (System.currentTimeMillis() < deadline) {
            val node = dev.findObject(By.descStartsWith("reply:"))
            val t = node?.contentDescription?.removePrefix("reply:") ?: ""
            if (t.isNotBlank() && !t.startsWith("اضغط على النبض") && !t.startsWith("بسمعك") && !t.startsWith("بفكر")) {
                text = t
                break
            }
            Thread.sleep(500)
        }
        shot("app_6_reply.png")
        File(instr.targetContext.filesDir, "flow_reply.txt").writeText(text)
        assertTrue("no reply arrived from Gemini: '$text'", text.isNotBlank())
        assertTrue("reply has no Arabic: $text", text.any { it in '\u0600'..'\u06FF' })
    }
}
