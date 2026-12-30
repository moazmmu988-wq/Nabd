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

    /**
     * Turning the service on is a secure setting, and the system sometimes ignores the first
     * write: it is set again until the service is actually bound.
     */
    private fun enableAccessibility(): Boolean {
        for (round in 0 until 3) {
            dev.executeShellCommand(
                "settings put secure enabled_accessibility_services " +
                    "com.moaz.nabd/com.moaz.nabd.NabdAccessibility"
            )
            dev.executeShellCommand("settings put secure accessibility_enabled 1")
            for (i in 0 until 16) {
                if (NabdAccessibility.connected()) return true
                Thread.sleep(500)
            }
        }
        return NabdAccessibility.connected()
    }

    @Test
    fun theServiceReadsTheScreenAndTapsOnce() {
        dev.executeShellCommand("am start -W -f 0x10008000 -n com.moaz.nabd/.MainActivity")
        if (dev.wait(Until.findObject(By.desc("splash-stage")), 6_000) != null) {
            dev.wait(Until.gone(By.desc("splash-stage")), 20_000)
        }
        assertNotNull("the app never came up", dev.wait(Until.findObject(By.descStartsWith("orb")), 25_000))
        Thread.sleep(800)

        // The app is up before the service is turned on: the system binds it to a live process.
        // Some emulator boots refuse to bind it at all; the phone is where this really runs.
        val bound = enableAccessibility()
        File(files(), "a11y_bound.txt").writeText("bound=$bound")
        org.junit.Assume.assumeTrue("the emulator did not bind the screen service", bound)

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

    /**
     * The knowledge layer, on the device: the Settings actions are the real ones, the app's own
     * screens can be listed, and «افتح الإعدادات على الواي فاي» really lands on Wi-Fi.
     */
    @Test
    fun theSettingsScreensOpenByName() {
        val ctx = InstrumentationRegistry.getInstrumentation().targetContext
        enableAccessibility()
        for (i in 0 until 20) {
            if (NabdAccessibility.connected()) break
            Thread.sleep(500)
        }
        val lines = StringBuilder()
        lines.appendLine("wifi=" + (SettingsScreens.WIFI == android.provider.Settings.ACTION_WIFI_SETTINGS))
        lines.appendLine("bluetooth=" + (SettingsScreens.BLUETOOTH == android.provider.Settings.ACTION_BLUETOOTH_SETTINGS))
        lines.appendLine("display=" + (SettingsScreens.DISPLAY == android.provider.Settings.ACTION_DISPLAY_SETTINGS))
        lines.appendLine("apps=" + (SettingsScreens.APPS == android.provider.Settings.ACTION_APPLICATION_SETTINGS))
        lines.appendLine("about=" + (SettingsScreens.ABOUT == android.provider.Settings.ACTION_DEVICE_INFO_SETTINGS))
        val icon = AppKnowledge.icon(ctx, "com.android.settings")
        lines.appendLine("icon=" + (icon != null) + " " + (icon?.width ?: 0) + "x" + (icon?.height ?: 0))

        val settings = Apps.find(ctx, "الإعدادات")
        lines.appendLine("found=" + (settings?.pkg ?: "none"))
        val screens = if (settings != null) AppKnowledge.screens(ctx, settings) else emptyList()
        lines.appendLine("screens=" + screens.size)
        lines.appendLine("names=" + screens.take(8).joinToString(", ") { it.label })
        File(files(), "a11y_knowledge.txt").writeText(lines.toString())
        assertNotNull("the icon did not load", icon)
        assertNotNull("«الإعدادات» did not resolve to an app", settings)

        val store = Store(ctx)
        val brain = NabdBrain(ctx, store, TimerController(ctx, store))
        // «الإعدادات» contains «عداد»: this must open Settings, not ask about a timer.
        val plain = brain.run("افتح الإعدادات")
        File(files(), "a11y_settings_plain.txt").writeText("ok=${plain.ok} title=${plain.title} detail=${plain.detail}")
        assertTrue("«افتح الإعدادات» did not open Settings: ${plain.detail}", plain.ok)
        assertTrue("it asked about a timer instead of opening Settings: ${plain.detail}", plain.title.contains("تطبيق") || plain.title.contains("شاشة"))

        val r = brain.run("افتح الإعدادات على الواي فاي")
        File(files(), "a11y_settings_cmd.txt").writeText("ok=${r.ok} title=${r.title} detail=${r.detail}")
        assertTrue("the screen command did not work: ${r.detail}", r.ok)
        assertNotNull(
            "Settings never came to the front",
            dev.wait(Until.findObject(By.pkg("com.android.settings")), 10_000)
        )
        Thread.sleep(1200)
        shot("a11y_settings.png")
        val on = NabdAccessibility.readScreenBlocking()
        File(files(), "a11y_settings_screen.txt").writeText(
            on.joinToString("\n") { it.text + " | " + it.desc }
        )
        assertNotNull(
            "the Wi-Fi screen did not come up, so the action opened something else",
            dev.wait(Until.hasObject(By.textContains("Wi-Fi")), 8_000)
        )

        val list = brain.run("شاشات الإعدادات")
        File(files(), "a11y_settings_list.txt").writeText("ok=${list.ok} detail=${list.detail}")
        assertTrue("listing the screens failed: ${list.detail}", list.ok)
    }
}
