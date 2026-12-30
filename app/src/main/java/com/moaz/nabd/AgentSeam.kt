package com.moaz.nabd

/**
 * The seam between نَبْض's router and an agent loop.
 *
 * Two things can now drive the phone, and they must never both own it:
 *
 *  - the router, which reads one sentence, works out the one command in it (or the few steps he
 *    said out loud, in his order), and runs them. Timers, reminders, money, «فاضل كام», the wake
 *    word, the voice, the Egyptian Arabic reading, the lessons he teaches: all of it lives there
 *    and none of it moves.
 *  - an agent loop, which takes a goal and works out its own steps: look at the screen, tap, look
 *    again, until the goal is met or it runs out of budget.
 *
 * This file is the boundary. It holds no ported code and depends on nothing outside the app, so
 * it exists and can be tested before the loop lands.
 *
 * ## The rule
 *
 * One sentence that one command can answer never enters the loop. Concretely, [AgentGate] sends a
 * sentence to the loop only when all of these hold:
 *
 *  1. the loop is installed **and** he has switched it on (`AgentPrefs`, off by default);
 *  2. the sentence is not a question and not talk: «ازاي اطبخ مكرونة» and «قولي نكتة» are words,
 *     and words go to the model, not to the phone;
 *  3. no step in it is a kind the loop must never run - a call, a message, money, a debt, a
 *     confirmation, a stated preference. Those spend, ring or speak in his name, and they belong
 *     to the command layer that asks him first;
 *  4. it either reads as nothing at all but is an imperative about the phone, or it reads as a plan
 *     whose steps do not exist as steps: «افتح الساعة وشغّل الإيقاف» is read today as two apps, and
 *     «الإيقاف» is not an app - he means a thing inside the one he just opened. That is the exact
 *     sentence the router cannot answer and a loop can.
 *
 * What is deliberately **not** a reason to enter the loop: a tap on a label. The router already
 * taps by searching the live screen for the words he said («افتح يوتيوب ودوس على البحث واكتب
 * قهوة» works today), so handing that to a loop would take a working sentence and make it slower
 * and less predictable. The loop only gets what the router provably cannot do.
 *
 * Everything else - one app, one screen, one tap, a timer, a reminder, a total, a log line - stays
 * exactly where it is. The gate returns [AgentGate.Decision.Single] and the router carries on as
 * it always has.
 *
 * ## The verbs
 *
 * The loop never gets raw access: no gestures, no coordinates, no accessibility node it can walk
 * itself. It plans, and every touch goes through [PhoneHandle], which the app implements over the
 * same primitives the command layer already uses. So a loop that goes wrong can waste steps, but
 * it cannot do anything the command layer could not do, and it cannot reach past the app in front.
 */
object AgentGate {

    /** What the router should do with one sentence. */
    sealed class Decision {
        /** The old way, untouched: one command, or the static plan of the steps he said. */
        object Single : Decision()

        /** Words only: a question, talk, something to answer. The model's job, never the phone's. */
        object Talk : Decision()

        /** A goal that needs steps on the phone. */
        data class Goal(val why: String, val budget: Budget = Budget()) : Decision()
    }

    /**
     * What the loop may spend. It is a guard, not a schedule: a goal that needs more than this is
     * a goal نَبْض should ask about, not one it should grind at while he waits.
     */
    data class Budget(val maxSteps: Int = 12, val maxMs: Long = 30_000L)

    /**
     * The kinds the loop must never run, whatever the sentence looks like. Each one either spends
     * his money, rings someone, or sends in his name, and each one already has a command that
     * asks him first. A goal that contains one is the command layer's, always.
     */
    val NEVER_THE_LOOP: Set<Egyptian.Kind> = setOf(
        Egyptian.Kind.CALL,
        Egyptian.Kind.WHATSAPP,
        Egyptian.Kind.SEND,
        Egyptian.Kind.CONFIRM,
        Egyptian.Kind.EXPENSE,
        Egyptian.Kind.INCOME,
        Egyptian.Kind.DEBT,
        Egyptian.Kind.PREFERENCE
    )

    /** The words that make a sentence a question, not an order. Folded, the way he says them. */
    private val QUESTION_WORDS = setOf(
        "ايه", "ايه؟", "ليه", "ازاي", "فين", "امتى", "متى", "مين", "كام", "هل", "معنى", "يعني"
    )

    /**
     * The routing decision for one sentence.
     *
     * @param enabled the loop is installed and he switched it on. When false the answer is always
     *   [Decision.Single], which is what keeps this branch behaviour-neutral until the port lands.
     * @param knowsApp whether the phone has an app by that name, the same question the router asks
     *   (`Apps.find`). A step that names something which is not an app is the router misreading a
     *   goal as a list of apps.
     */
    fun decide(
        raw: String,
        enabled: Boolean,
        knowsApp: (String) -> Boolean = { false }
    ): Decision {
        val text = raw.trim()
        if (text.isEmpty()) return Decision.Single
        if (!enabled) return Decision.Single

        val plan = Egyptian.plan(text)

        // Nothing to do with the phone at all: it is a question or it is talk.
        if (plan.isEmpty()) {
            return when {
                questionShaped(text) -> Decision.Talk
                imperativeShaped(text) -> Decision.Goal("مفيش خطة، والجملة أمر على الموبايل")
                else -> Decision.Talk
            }
        }

        // Money, a call, a message, a promise about how to answer him: not the loop's.
        if (plan.any { it.kind in NEVER_THE_LOOP }) return Decision.Single

        // One step is one command, however it reads - with one exception below.
        if (plan.size < 2) {
            // «شغّل X» where X is not an app: he wants a thing running, and the thing lives inside
            // some app. «افتح X» where X is not an app is a name he got wrong, and that keeps
            // today's honest «مش لاقي تطبيق» instead of a loop guessing at it.
            val one = plan.firstOrNull()
            if (one != null && one.kind == Egyptian.Kind.OPEN_APP && one.target.isNotBlank() &&
                !knowsApp(one.target) && startsWithStateVerb(text)
            ) {
                return Decision.Goal("«${one.target}» مش تطبيق، وهو عايز يشغّله")
            }
            return Decision.Single
        }

        // Several steps, and one of them names something that is not an app: the router read a
        // goal as a list of apps. «افتح الساعة وشغّل الإيقاف» is the sentence this is for.
        val notAnApp = plan.firstOrNull {
            it.kind == Egyptian.Kind.OPEN_APP && it.target.isNotBlank() && !knowsApp(it.target)
        }
        if (notAnApp != null) {
            return Decision.Goal("«${notAnApp.target}» مش تطبيق، فهو عايز حاجة جوه التطبيق اللي فتحه")
        }

        return Decision.Single
    }

    private fun tokens(text: String): List<String> =
        text.split(Regex("\\s+")).map { Egyptian.foldWord(it) }.filter { it.isNotEmpty() }

    private fun questionShaped(text: String): Boolean = tokens(text).any { it in QUESTION_WORDS }

    private fun imperativeShaped(text: String): Boolean =
        tokens(text).take(2).any { Egyptian.isVerb(it) }

    /** The verbs that ask for a thing to be running, not for an app to be launched. */
    private val STATE_VERBS = setOf("شغل", "فعّل", "فعل", "ابدأ", "ابدا", "اقفل", "قفل")

    private fun startsWithStateVerb(text: String): Boolean =
        tokens(text).firstOrNull()?.let { it in STATE_VERBS } == true
}

/**
 * What a loop is allowed to do on the phone.
 *
 * Small on purpose. The loop decides *what* to do; these verbs are the only way it can do it, so
 * every tap and every keystroke is the same one the command layer uses, with the same search, the
 * same wait, and the same refusal when the accessibility service is off. Nothing here can inject a
 * gesture at a coordinate, read a field the app would not read, or leave the app in front.
 */
interface PhoneHandle {
    /** What is on the screen now, one line per thing he could point at. */
    fun read(): String

    /** Open an app by the name he says («الساعة»، «واتساب»). */
    fun openApp(spoken: String): Boolean

    /** Tap the thing with that label, searching the screen for it. */
    fun tap(label: String): Boolean

    /** Type into the field he named, or into the one in front when the name is empty. */
    fun type(what: String, where: String = ""): Boolean

    fun scrollDown(): Boolean
    fun scrollUp(): Boolean
    fun back(): Boolean
    fun home(): Boolean

    /** Wait for a label to appear, up to [ms]. False means it did not. */
    fun waitFor(label: String, ms: Long = 3_000): Boolean
}

/**
 * The loop itself. One goal in, one outcome out.
 *
 * [say] is how it tells him what it is doing, and it is a callback rather than a speaker: the app
 * decides how he hears it (voice, card, log), and the loop never talks to him on its own.
 */
interface AgentLoop {
    /** A name for the log, so a wrong step can be traced to the loop that took it. */
    val name: String

    fun run(
        goal: String,
        why: String,
        phone: PhoneHandle,
        budget: AgentGate.Budget,
        say: (String) -> Unit
    ): AgentOutcome
}

/** How a goal ended. Nothing here is a silent failure: every branch is something to tell him. */
sealed class AgentOutcome {
    /** It did what he asked. [said] is the one sentence he hears. */
    data class Done(val said: String) : AgentOutcome()

    /** It needs him: a choice, a permission, a word. [question] is what to ask. */
    data class Blocked(val why: String, val question: String = "") : AgentOutcome()

    /** It tried and could not, and it says why instead of pretending. */
    data class Failed(val why: String) : AgentOutcome()
}

/**
 * Where the ported loop registers itself, and nowhere else. Until something calls [install], the
 * app has no loop, [AgentGate] answers [AgentGate.Decision.Single] for everything, and نَبْض
 * behaves exactly as it does today. The port lands by calling this one function from the app's
 * start-up; nothing else in the app has to change.
 */
object AgentLoops {

    @Volatile
    var installed: AgentLoop? = null
        private set

    /** The ported loop calls this once, with itself. */
    fun install(loop: AgentLoop) {
        installed = loop
    }

    /** Off again: the gate goes back to saying «one command» for everything. */
    fun forget() {
        installed = null
    }
}
