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
 * The live path: the orb starts with the microphone open and listens for «يا نبض» on its own.
 * On the emulator this is the part that can take the device down, so it runs last and alone,
 * and everything it needs to say is already on disk before it starts.
 */
@RunWith(AndroidJUnit4::class)
class OverlayMicTest {

    private val dev: UiDevice
        get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    private fun shot(name: String) {
        dev.takeScreenshot(File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, name))
    }

    @Test
    fun theOrbListensForTheWakeWordOnItsOwn() {
        dev.executeShellCommand("am start -W -f 0x10008000 -n com.moaz.nabd/.MainActivity")
        if (dev.wait(Until.findObject(By.desc("splash-stage")), 6_000) != null) {
            dev.wait(Until.gone(By.desc("splash-stage")), 20_000)
        }
        assertNotNull("orb never appeared", dev.wait(Until.findObject(By.descStartsWith("orb")), 25_000))
        Thread.sleep(600)

        val toggle = dev.wait(Until.findObject(By.desc("overlay-toggle")), 8000)
        assertNotNull("the outside-the-app control is missing", toggle)
        toggle.click()
        // The floating orb hides while نَبْض's own screen is in front, so it is looked for over
        // the launcher — which is where he would see it anyway.
        for (attempt in 0 until 4) {
            dev.pressHome()
            Thread.sleep(700)
            if (dev.currentPackageName != "com.moaz.nabd") break
        }
        Thread.sleep(600)
        assertNotNull(
            "the floating orb never appeared with the microphone open",
            dev.wait(Until.findObject(By.descStartsWith("overlay-orb:")), 15_000)
        )
        Thread.sleep(1500)
        shot("overlay_mic_listening.png")
        // The recogniser is live: the state only leaves IDLE if the loop is running.
        assertNotNull(
            "the orb is not listening for the wake word",
            dev.wait(Until.findObject(By.desc("overlay-orb:IDLE")), 6000)
        )
    }
}
