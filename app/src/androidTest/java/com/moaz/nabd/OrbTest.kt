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

/** The six orb states, pinned and photographed. */
@RunWith(AndroidJUnit4::class)
class OrbTest {

    private val dev: UiDevice
        get() = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())

    private fun shot(name: String) {
        dev.takeScreenshot(File(InstrumentationRegistry.getInstrumentation().targetContext.filesDir, name))
    }

    private fun launch(mode: String, state: String, freezeAt: Long, tab: String = "home") {
        dev.executeShellCommand(
            "am start -W -f 0x10008000 -n com.moaz.nabd/.Harness --es mode $mode --es state $state " +
                "--es tab $tab --el freezeAtMs $freezeAt"
        )
        Thread.sleep(500)
        if (mode == "orb") {
            // The orb carries its state in its description: a stale screen cannot pass for a new one.
            assertNotNull(
                "the $state orb never appeared",
                dev.wait(Until.findObject(By.desc("orb:" + state)), 8000)
            )
        } else {
            assertNotNull("screen missing", dev.wait(Until.findObject(By.desc("dock:" + if (tab == "expenses") "المصاريف" else "الأجندة")), 6000))
        }
    }

    @Test
    fun states() {
        launch("orb", "IDLE", 900)
        shot("orb_idle.png")
        launch("orb", "LISTENING", 900)
        shot("orb_listening.png")
        launch("orb", "THINKING", 900)
        shot("orb_thinking.png")
        launch("orb", "SPEAKING", 900)
        shot("orb_speaking.png")
        launch("orb", "SUCCESS", 600)
        shot("orb_success.png")
        launch("orb", "ERROR", 600)
        shot("orb_error.png")
    }

    @Test
    fun screens() {
        launch("screen", "IDLE", 0, tab = "expenses")
        shot("screen_expenses.png")
        launch("screen", "IDLE", 0, tab = "agenda")
        shot("screen_agenda.png")
        launch("orb", "IDLE", 900, tab = "home")
        shot("screen_home.png")
    }
}
