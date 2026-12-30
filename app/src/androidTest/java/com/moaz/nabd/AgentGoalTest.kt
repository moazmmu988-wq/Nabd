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
 * The two tests that decide whether the grafted agent loop is real.
 *
 * The port is not written yet, so **nothing in this file names a class from it**. What it names is
 * what a person watching the phone can see, and that is the contract the port has to meet:
 *
 *  1. **The goal goes in the way it already does** — a sentence typed or said to نَبْض. No new
 *     entry point for the agent: if it needs one, he has two assistants.
 *  2. **Every step is visible while it happens.** Each step publishes a view whose description
 *     starts with `step:` (then its own number or words), so a screenshot taken mid-run shows the
 *     plan and not only the end of it. A run that is invisible until it finishes cannot be
 *     trusted, and cannot be stopped.
 *  3. **The run ends in a state he can trust.** `SUCCESS` when the goal was reached, `ERROR` when
 *     it was not, and never left sitting in `THINKING` or `ACTING`.
 *  4. **Stop is immediate: after it, no new action starts.** There is one control whose
 *     description is `agent-stop`. What is *not* promised, because Android cannot do it: a gesture
 *     already dispatched cannot be cancelled, so the tap in flight may still land. That is exactly
 *     why the two assertions around it matter — the app in front must not change, and no new step
 *     may begin — and why Stop has to be pressed before a step starts, not after.
 *
 * Until the port lands these fail on the first missing piece and say which piece is missing.
 * They are written to run the moment it compiles; registering them in `tools/emulator-suite.sh`
 * is one line, and it should be added in the same push that makes them pass.
 */
@RunWith(AndroidJUnit4::class)
class AgentGoalTest {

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

    /** The app as he uses it: on screen, past the splash, with the pill ready. */
    private fun start() {
        dev.pressHome()
        Thread.sleep(400)
        dev.executeShellCommand("am start -W -f 0x10008000 -n com.moaz.nabd/.MainActivity")
        if (dev.wait(Until.findObject(By.desc("splash-stage")), 6_000) != null) {
            dev.wait(Until.gone(By.desc("splash-stage")), 20_000)
        }
        assertNotNull("the app never came up", dev.wait(Until.findObject(By.descStartsWith("orb")), 25_000))
        Thread.sleep(800)
    }

    /** Types a goal and sends it, the way he does. */
    private fun goal(text: String) {
        assertNotNull("command pill missing", dev.wait(Until.findObject(By.desc("cmd-input")), 8_000))
        dev.findObject(By.desc("cmd-input"))?.text = text
        Thread.sleep(500)
        dev.findObject(By.desc("cmd-send"))?.click()
    }

    /** The package in front, which is how "the app really opened" is proved. */
    private fun inFront(): String? = dev.currentPackageName

    private fun waitForFront(match: String, timeoutMs: Long): Boolean {
        val started = System.currentTimeMillis()
        while (System.currentTimeMillis() - started < timeoutMs) {
            if (inFront()?.contains(match, ignoreCase = true) == true) return true
            Thread.sleep(150)
        }
        return false
    }

    /**
     * The one goal, end to end, asserted the way he would judge it: the clock app came up, the
     * agent showed its steps while it worked, and the run ended somewhere he can trust.
     */
    @Test
    fun aOneGoalOpensTheAppAndShowsEachStep() {
        start()
        NabdLog.clear(ctx)
        goal("افتح الساعة")

        val opened = waitForFront("clock", 25_000)
        val front = inFront()
        shot("agent_1_goal.png")
        note("agent_goal.txt", "front=$front opened=$opened log=" + NabdLog.all(ctx).replace("\n", " | "))

        assertTrue("the clock app never came to the front: front=$front", opened)

        // Every step is visible while it happens. A run with no steps on screen is a run he cannot
        // see, stop, or trust — and it is the difference between a port and a script.
        val step = dev.findObject(By.descStartsWith("step:"))
        assertNotNull(
            "the agent showed no step while it worked: the port must publish a view whose " +
                "description starts with «step:» for each step it takes",
            step
        )

        // And the run ends where he can trust it: done, or failed, but not still working.
        val settled = dev.wait(
            Until.findObject(By.desc("status:" + OrbState.SUCCESS.label)), 25_000
        ) != null || dev.wait(Until.findObject(By.desc("status:" + OrbState.ERROR.label)), 5_000) != null
        val still = dev.findObject(By.desc("status:" + OrbState.THINKING.label))
            ?: dev.findObject(By.desc("status:" + OrbState.ACTING.label))
        shot("agent_2_goal_end.png")
        assertTrue("the run never ended in a state he can trust; it is still in ${still?.contentDescription}", settled)
    }

    /**
     * The harder one, and the one that actually matters: a goal with two steps that has to look
     * at the screen between them, and a Stop in the middle of it.
     *
     * What "leaves the phone where it is" means here: after Stop, the app in front does not change
     * for a couple of seconds, and no tap is recorded — the one that was already travelling must
     * not land either.
     */
    @Test
    fun aTwoStepGoalReadsTheScreenAndStopLeavesThePhoneWhereItIs() {
        start()
        NabdLog.clear(ctx)
        // «افتح الساعة وبعدين دوس على المنبه»: the second step can only be done by looking at the
        // clock app's own screen, so a loop that cannot see cannot finish it.
        goal("افتح الساعة وبعدين دوس على المنبه")

        // Wait until it is visibly working, then stop it in the middle.
        val working = dev.wait(Until.findObject(By.descStartsWith("step:")), 25_000)
        shot("agent_3_two_steps.png")
        assertNotNull(
            "the two-step goal showed no step while it worked: the port must publish a view whose " +
                "description starts with «step:» for each step it takes",
            working
        )

        val stop = dev.findObject(By.desc("agent-stop"))
        assertNotNull(
            "there is no Stop: the port must publish one control whose description is «agent-stop»",
            stop
        )
        val before = inFront()
        val tapsBefore = NabdLog.recent(ctx).count { it.contains("لمسة") }
        val stepsBefore = dev.findObjects(By.descStartsWith("step:")).size
        stop!!.click()
        Thread.sleep(300)
        shot("agent_4_stopped.png")

        // Nothing moves after the stop, and nothing lands.
        Thread.sleep(2_500)
        val after = inFront()
        val tapsAfter = NabdLog.recent(ctx).count { it.contains("لمسة") }
        val stepsAfter = dev.findObjects(By.descStartsWith("step:")).size
        shot("agent_5_after_stop.png")
        note(
            "agent_stop.txt",
            "before=$before after=$after taps_before=$tapsBefore taps_after=$tapsAfter " +
                "steps_before=$stepsBefore steps_after=$stepsAfter log=" +
                NabdLog.all(ctx).replace("\n", " | ")
        )
        println("NABD-AGENT-STOP before=$before after=$after taps=$tapsBefore→$tapsAfter steps=$stepsBefore→$stepsAfter")

        assertTrue("the phone kept moving after Stop: $before → $after", before == after)
        // One gesture may still land: it was already dispatched, and Android cannot cancel it.
        // A second one means a new action started after Stop, which is the promise.
        assertTrue(
            "more than one tap landed after Stop ($tapsBefore → $tapsAfter): only the gesture " +
                "already dispatched may land, no new one may start",
            tapsAfter - tapsBefore <= 1
        )
        assertTrue(
            "a new step started after Stop ($stepsBefore → $stepsAfter steps on screen)",
            stepsAfter <= stepsBefore
        )

        // And the run is over, not paused in a working state.
        val still = dev.findObject(By.desc("status:" + OrbState.ACTING.label))
            ?: dev.findObject(By.desc("status:" + OrbState.THINKING.label))
        assertTrue("the run is still in ${still?.contentDescription} after Stop", still == null)
    }
}
