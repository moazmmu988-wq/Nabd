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

/** The orb itself: resting, the activation burst frame by frame, and thinking. */
@RunWith(AndroidJUnit4::class)
class OrbTest {

    private val dev: UiDevice
        get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    private fun shot(name: String) {
        dev.takeScreenshot(File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, name))
    }

    private fun launch(phase: String, freezeAt: Long) {
        dev.executeShellCommand(
            "am start -W -f 0x10008000 -n com.moaz.nabd/.Harness --es mode orb --es phase $phase --el freezeAtMs $freezeAt"
        )
        Thread.sleep(400)
        assertNotNull("orb stage missing", dev.wait(Until.findObject(By.desc("orb")), 6000))
    }

    @Test
    fun resting() {
        launch("REST", 0)
        shot("orb_rest.png")
    }

    @Test
    fun activationFrames() {
        for (t in longArrayOf(60, 150, 300, 600, 900, 1400, 2000, 2400)) {
            launch("LISTENING", t)
            shot("orb_activation_${t}ms.png")
        }
    }

    @Test
    fun thinking() {
        launch("THINKING", 1200)
        shot("orb_thinking.png")
    }

    @Test
    fun speaking() {
        launch("SPEAKING", 800)
        shot("orb_speaking.png")
    }
}
