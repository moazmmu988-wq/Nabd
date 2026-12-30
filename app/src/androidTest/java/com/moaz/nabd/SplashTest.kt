package com.moaz.nabd

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** The launch motion: pinned frames, the hold until the home screen is ready, and the name. */
@RunWith(AndroidJUnit4::class)
class SplashTest {

    private val dev: UiDevice
        get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    private fun shot(name: String) {
        dev.takeScreenshot(File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, name))
    }

    private fun launch(mode: String, freezeAt: Long?, loadMs: Long = 0L, phase: String = "REST") {
        val extra = if (freezeAt != null) "--el freezeAtMs $freezeAt" else ""
        dev.executeShellCommand(
            "am start -W -f 0x10008000 -n com.moaz.nabd/.Harness --es mode $mode --el loadMs $loadMs --es phase $phase $extra"
        )
        Thread.sleep(400)
    }

    @Test
    fun frames() {
        dev.executeShellCommand("settings put global animator_duration_scale 1.0")
        for (t in longArrayOf(300, 900, 1500, 2100, 2700, 3000, 3300)) {
            launch("splash", freezeAt = t)
            assertNotNull("splash missing at ${t}ms", dev.wait(Until.findObject(By.desc("splash-stage")), 6000))
            shot("splash_${t}ms.png")
        }
    }

    @Test
    fun nameAppearsAfterTheMotion() {
        launch("splash", freezeAt = 2100)
        assertNull("the name showed before the motion ended", dev.findObject(By.desc("splash-name")))
        launch("splash", freezeAt = 3300)
        assertNotNull("the name never appeared", dev.wait(Until.findObject(By.desc("splash-name")), 4000))
        shot("splash_name.png")
    }

    /** Load deliberately slowed to 9s: the splash must hold, not vanish. */
    @Test
    fun holdsUntilReady() {
        dev.executeShellCommand("settings put global animator_duration_scale 1.0")
        val t0 = android.os.SystemClock.elapsedRealtime()
        launch("splash", freezeAt = null, loadMs = 9_000)
        fun at(ms: Long, name: String) {
            val left = ms - (android.os.SystemClock.elapsedRealtime() - t0)
            if (left > 0) Thread.sleep(left)
            shot(name)
        }
        at(1_200, "hold_1_2s.png")
        at(3_000, "hold_3_0s.png")
        at(5_000, "hold_5_0s.png")
        at(7_500, "hold_7_5s.png")
        assertNotNull("splash vanished before the load finished", dev.findObject(By.desc("splash-stage")))
        val gone = dev.wait(Until.gone(By.desc("splash-stage")), 12_000)
        org.junit.Assert.assertTrue("splash never handed over", gone)
        shot("hold_after_load.png")
    }
}
