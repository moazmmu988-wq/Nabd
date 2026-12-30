package com.moaz.nabd

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The seam, held by name: what the loop may take and what it may never take.
 *
 * The point of these tests is the sentence that must **not** move. Everything نَبْض already answers
 * in one command is pinned here with the loop switched on, because the day one of these starts
 * returning [AgentGate.Decision.Goal] is the day a working sentence got slower and less
 * predictable for no gain. The loop only gets what the router provably cannot do.
 */
class AgentSeamTest {

    /** The apps that are really on his phone, as far as the gate is concerned. */
    private val onThePhone = setOf("الساعة", "واتساب", "يوتيوب", "الإعدادات", "الكاميرا")

    private fun decide(sentence: String, enabled: Boolean = true) =
        AgentGate.decide(sentence, enabled) { it in onThePhone }

    // ---- one command stays one command ----

    @Test
    fun `a sentence one command answers never enters the loop`() {
        val oneCommand = listOf(
            "شغّل تايمر 5 دقايق",
            "فاضل كام على المؤقت",
            "وقف المؤقت",
            "فكرني بكرة الساعة 9",
            "دفعت 50 جنيه بنزين",
            "ايه مالي",
            "افتح واتساب",
            "اقرا الشاشة",
            "روح للرئيسية",
            "افتح الإعدادات على الواي فاي"
        )
        for (s in oneCommand) {
            assertEquals("«$s» must stay with the router", AgentGate.Decision.Single, decide(s))
        }
    }

    @Test
    fun `a plan of steps he said out loud stays with the router`() {
        // Both of these work today: the router taps by searching the live screen for the label.
        assertEquals(AgentGate.Decision.Single, decide("افتح الإعدادات ودوس على الواي فاي"))
        assertEquals(AgentGate.Decision.Single, decide("افتح يوتيوب ودوس على البحث واكتب قهوة"))
    }

    @Test
    fun `a question or talk goes to words, never to the phone`() {
        assertEquals(AgentGate.Decision.Talk, decide("ازاي اطبخ مكرونة"))
        assertEquals(AgentGate.Decision.Talk, decide("قولي نكتة"))
        assertEquals(AgentGate.Decision.Talk, decide("ايه عاصمة فرنسا"))
    }

    // ---- what the loop is for ----

    @Test
    fun `a goal read as two apps is a goal`() {
        val decision = decide("افتح الساعة وشغّل الإيقاف")
        assertTrue("got $decision", decision is AgentGate.Decision.Goal)
    }

    @Test
    fun `a thing to run that is not an app is a goal`() {
        assertTrue(decide("شغّل الإيقاف") is AgentGate.Decision.Goal)
    }

    @Test
    fun `a name he got wrong is not a goal`() {
        // «افتح» + something that is not an app: today's honest «مش لاقي تطبيق» is the right
        // answer, and a loop would only guess at it.
        assertEquals(AgentGate.Decision.Single, decide("افتح الإيقواف"))
    }

    @Test
    fun `a goal carries a budget`() {
        val decision = decide("افتح الساعة وشغّل الإيقاف") as AgentGate.Decision.Goal
        assertEquals(12, decision.budget.maxSteps)
        assertEquals(30_000L, decision.budget.maxMs)
        assertTrue(decision.why.isNotBlank())
    }

    // ---- what the loop may never take ----

    @Test
    fun `money a call or a message is never the loop's`() {
        val notTheLoop = listOf(
            "اتصل بماما",
            "اتصل بماما وابعت واتساب لروري اني جاي",
            "دفعت 50 جنيه وابعت واتساب لروري",
            "ضيف مهمة واتصل بماما"
        )
        for (s in notTheLoop) {
            assertEquals("«$s» must stay with the router", AgentGate.Decision.Single, decide(s))
        }
    }

    @Test
    fun `every kind in the never list is really in it`() {
        val must = listOf(
            Egyptian.Kind.CALL, Egyptian.Kind.WHATSAPP, Egyptian.Kind.SEND,
            Egyptian.Kind.CONFIRM, Egyptian.Kind.EXPENSE, Egyptian.Kind.INCOME,
            Egyptian.Kind.DEBT, Egyptian.Kind.PREFERENCE
        )
        for (k in must) assertTrue("$k must never reach the loop", k in AgentGate.NEVER_THE_LOOP)
    }

    // ---- the switch ----

    @Test
    fun `with the loop off nothing moves at all`() {
        for (s in listOf("افتح الساعة وشغّل الإيقاف", "شغّل الإيقاف", "ازاي اطبخ مكرونة")) {
            assertEquals(AgentGate.Decision.Single, decide(s, enabled = false))
        }
    }

    @Test
    fun `a loop registers itself in one call and leaves the same way`() {
        val loop = RecordingLoop()
        AgentLoops.install(loop)
        assertEquals(loop, AgentLoops.installed)
        AgentLoops.forget()
        assertNull(AgentLoops.installed)
    }

    // ---- the contract a ported loop has to keep ----

    @Test
    fun `a loop gets the goal the why the budget and the phone verbs, and nothing else`() {
        val loop = RecordingLoop()
        val phone = RecordingPhone()
        val said = ArrayList<String>()
        val outcome = loop.run(
            "افتح الساعة وشغّل الإيقاف",
            "«الإيقاف» مش تطبيق",
            phone,
            AgentGate.Budget(maxSteps = 3, maxMs = 1_000L)
        ) { said.add(it) }

        assertTrue(outcome is AgentOutcome.Done)
        assertEquals(listOf("read", "tap:الإيقاف"), phone.calls)
        assertNotNull(said.firstOrNull())
        assertEquals("the loop must respect the budget it was given", 3, loop.stepsSeen)
    }

    /** A loop that does the smallest possible thing, to prove the interface is enough. */
    private class RecordingLoop : AgentLoop {
        var stepsSeen = 0
        override val name: String = "test-loop"
        override fun run(
            goal: String,
            why: String,
            phone: PhoneHandle,
            budget: AgentGate.Budget,
            say: (String) -> Unit
        ): AgentOutcome {
            say("بشوف الشاشة")
            phone.read()
            stepsSeen = budget.maxSteps
            return if (phone.tap("الإيقاف")) AgentOutcome.Done("شغّلت الإيقاف") else AgentOutcome.Failed("مقدرتش")
        }
    }

    private class RecordingPhone : PhoneHandle {
        val calls = ArrayList<String>()
        override fun read(): String { calls.add("read"); return "الإيقاف\nتصفير" }
        override fun openApp(spoken: String): Boolean { calls.add("open:$spoken"); return true }
        override fun tap(label: String): Boolean { calls.add("tap:$label"); return true }
        override fun type(what: String, where: String): Boolean { calls.add("type:$what"); return true }
        override fun scrollDown(): Boolean { calls.add("down"); return true }
        override fun scrollUp(): Boolean { calls.add("up"); return true }
        override fun back(): Boolean { calls.add("back"); return true }
        override fun home(): Boolean { calls.add("home"); return true }
        override fun waitFor(label: String, ms: Long): Boolean { calls.add("wait:$label"); return true }
    }
}
