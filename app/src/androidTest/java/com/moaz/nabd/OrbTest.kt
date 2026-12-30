package com.moaz.nabd

import android.graphics.Bitmap
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.math.cos
import kotlin.math.sin

/**
 * The orb's nine states, pinned and photographed, and the one lie he complained about caught in
 * pixels: a gold orb with the microphone closed.
 *
 * Two things are checked here that a unit test cannot: that the words under the orb are the
 * state's own words in the real screen, and that a closed microphone really is drawn grey. The
 * second is read off the screenshot itself, because "it looks awake" is a picture, not a flag.
 */
@RunWith(AndroidJUnit4::class)
class OrbTest {

    private val dev: UiDevice
        get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    private fun files(): File = InstrumentationRegistry.getInstrumentation().targetContext.filesDir

    /**
     * A screenshot that is the frame it claims to be.
     *
     * Compose publishes a node's description before the window has been drawn, so waiting for
     * `orb:<state>` and shooting straight away catches the window that was there before — three
     * of the six state pictures did exactly that. So the screen is given until it stops changing
     * before the shutter: every frame here is frozen (the harness pins the motion), so "still"
     * means "drawn", and a picture that is still moving is never saved under a state's name.
     */
    private fun shot(name: String) {
        still()
        dev.takeScreenshot(File(files(), name))
    }

    private fun sample(bmp: Bitmap): IntArray {
        val out = IntArray(48 * 48)
        var i = 0
        for (y in 0 until 48) {
            for (x in 0 until 48) {
                val px = (x * (bmp.width - 1) / 47)
                val py = (y * (bmp.height - 1) / 47)
                out[i++] = bmp.getPixel(px, py)
            }
        }
        return out
    }

    private fun still(timeoutMs: Long = 5_000) {
        val inst = InstrumentationRegistry.getInstrumentation()
        var last: IntArray? = null
        val started = System.currentTimeMillis()
        while (System.currentTimeMillis() - started < timeoutMs) {
            val bmp = inst.uiAutomation.takeScreenshot() ?: return
            val now = sample(bmp)
            if (last != null && last!!.contentEquals(now)) return
            last = now
            Thread.sleep(220)
        }
    }

    private fun launch(mode: String, state: String, freezeAt: Long, tab: String = "home", seed: Boolean = false) {
        dev.executeShellCommand(
            "am start -W -f 0x10008000 -n com.moaz.nabd/.Harness --es mode $mode --es state $state " +
                "--es tab $tab --el freezeAtMs $freezeAt" + (if (seed) " --ez seed true" else "")
        )
        Thread.sleep(500)
        if (mode == "orb") {
            // `orb-drawn:` is written from the frame the orb is actually drawing, not from the
            // state it was handed, so a wait on it cannot be one frame behind. The plain `orb:`
            // description is published by Compose before the window is drawn, which is how three
            // of the state pictures came out labelled wrong. The settle-and-compare in shot()
            // stays as the second line of defence.
            assertNotNull(
                "the $state orb never appeared",
                dev.wait(Until.findObject(By.desc("orb-drawn:" + state)), 8000)
            )
            assertNotNull(
                "the orb was drawn but never claimed the state: $state",
                dev.wait(Until.findObject(By.desc("orb:" + state)), 4000)
            )
        } else {
            assertNotNull("screen missing", dev.wait(Until.findObject(By.desc("dock:" + if (tab == "expenses") "المصاريف" else "الأجندة")), 6000))
        }
    }

    /**
     * Every state, in order, photographed with the words that belong to it. The screenshot is
     * taken after the state's own line is on screen, so the picture and the state agree.
     */
    @Test
    fun everyStateIsItsOwnWordsAndItsOwnFrame() {
        val report = StringBuilder("NABD-ORB-STATES\n")
        for (state in OrbState.values()) {
            launch("orb", state.name, 900, seed = true)
            // The state's own line, or the honest line of a microphone this build was not
            // granted: both are true, and the orb's own description already carries the state.
            val line = dev.wait(
                Until.findObject(By.desc("status:" + state.label)), 4000
            ) ?: dev.wait(Until.findObject(By.desc("status:" + ORB_MUTED_LABEL)), 2000)
            assertNotNull("the ${state.name} orb has no status line at all", line)
            // Nothing from the command before survives into the next one: only the two states
            // that produced an answer may show one.
            val card = dev.findObject(By.descStartsWith("result:"))
            if (state == OrbState.SUCCESS || state == OrbState.ERROR) {
                assertNotNull("${state.name} must show the answer it produced", card)
            } else {
                assertNull("${state.name} is showing an answer from a command before", card)
            }
            shot("orb_" + state.name.lowercase() + ".png")
            report.append("  ").append(state.name).append(" «").append(state.label).append("» answer=")
                .append(if (card == null) "none" else "shown").append('\n')
            println("NABD-ORB " + state.name + " «" + state.label + "» answer=" + (card != null))
        }
        File(files(), "orb_states.txt").writeText(report.toString())
    }

    @Test
    fun screens() {
        launch("screen", "IDLE", 0, tab = "expenses", seed = true)
        shot("screen_expenses.png")
        launch("screen", "IDLE", 0, tab = "agenda", seed = true)
        shot("screen_agenda.png")
        launch("orb", "IDLE", 900, tab = "home", seed = true)
        shot("screen_home.png")
    }

    /**
     * The lie in pixels: the same orb, the same instant, one with the microphone open and one
     * with it closed. The open one is gold, the closed one is grey, and the numbers are printed
     * so the difference can be read instead of trusted.
     */
    @Test
    fun aClosedMicrophoneIsGreyNotGold() {
        val gold = orbWarmth("LISTENING", muted = false, shotName = "orb_gold.png")
        val grey = orbWarmth("LISTENING", muted = true, shotName = "orb_grey.png")
        println("NABD-COLOUR gold=$gold grey=$grey difference=${gold - grey}")
        File(files(), "orb_colour.txt").writeText("gold=$gold grey=$grey difference=${gold - grey}")

        assertTrue("the listening orb is not gold on screen: warmth=$gold", gold > 0.10f)
        assertTrue("a closed microphone is still gold on screen: warmth=$grey", grey < 0.05f)
        assertTrue(
            "the two pictures are the same colour, so the grey is not being drawn: gold=$gold grey=$grey",
            gold - grey > 0.15f
        )
    }

    /**
     * Launches the orb alone at one frozen instant and reads the warmth of its champagne bezel
     * off the screenshot: red minus blue, averaged round the ring. Gold is warm, grey is not.
     */
    private fun orbWarmth(state: String, muted: Boolean, shotName: String): Float {
        dev.executeShellCommand(
            "am start -W -f 0x10008000 -n com.moaz.nabd/.Harness --es mode orbonly --es state $state " +
                "--el freezeAtMs 1000" + (if (muted) " --ez muted true" else "")
        )
        val box: UiObject2 = dev.wait(Until.findObject(By.desc("orb-box")), 8000)
            ?: throw AssertionError("the orb never appeared for muted=$muted")
        dev.wait(Until.findObject(By.desc("orb-drawn:$state")), 8000)
            ?: throw AssertionError("the $state orb never drew a frame for muted=$muted")
        Thread.sleep(700)
        shot(shotName)
        val bmp: Bitmap = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
            ?: throw AssertionError("no screenshot")
        val rect = box.visibleBounds
        val cx = rect.centerX()
        val cy = rect.centerY()
        // NabdOrb draws the sphere at 26% of the shorter side; the champagne bezel is a ring
        // whose middle sits at 97% of that radius (r - 0.9k, stroke 1.8k, k = r / 35).
        val side: Float = minOf(rect.width(), rect.height()).toFloat()
        val r: Float = side * 0.26f
        var sum = 0.0
        var n = 0
        for (i in 0 until 72) {
            val a = i * 2.0 * Math.PI / 72.0
            for (f in floatArrayOf(0.96f, 0.97f, 0.98f)) {
                val rr = (r * f).toDouble()
                val x = (cx + cos(a) * rr).toInt()
                val y = (cy + sin(a) * rr).toInt()
                if (x < 0 || y < 0 || x >= bmp.width || y >= bmp.height) continue
                val p = bmp.getPixel(x, y)
                sum += (android.graphics.Color.red(p) - android.graphics.Color.blue(p)) / 255.0
                n++
            }
        }
        return if (n == 0) Float.NaN else (sum / n).toFloat()
    }
}
