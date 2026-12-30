package com.moaz.nabd

import com.moaz.nabd.Egyptian.Kind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The sentences he says, read the way نَبْض has to read them.
 *
 * Every case below is something معاذ says out loud to the app, and every expectation is what the
 * app must do with it. This is the file that stops a change to [Egyptian] from quietly making him
 * repeat himself: the sentences that work today are pinned, and the ones that do not are pinned
 * by name in [EgyptianGapsTest].
 *
 * Each test prints one line per sentence it read, so a CI run says what was understood rather
 * than only that nothing failed.
 */
class EgyptianTest {

    private fun show(sentence: String, step: Egyptian.Step) {
        println("NABD-READ «$sentence» → ${step.kind} target=«${step.target}» extra=«${step.extra}»")
    }

    private fun read(sentence: String, knows: (String) -> Boolean = { false }): Egyptian.Step =
        Egyptian.parse(sentence, knows).also { show(sentence, it) }

    // ---- a half sentence ------------------------------------------------------

    /**
     * He says «افتح» and waits, or the recogniser cuts him off after one word. The app must know
     * what he was starting and ask the one question that finishes it, instead of guessing a
     * target it never heard or pretending it did the thing.
     */
    @Test
    fun aHalfSentenceAsksOneQuestionInsteadOfGuessing() {
        val half = listOf(
            "افتح" to Kind.OPEN_APP,
            "دوس" to Kind.TAP,
            "اكتب" to Kind.TYPE,
            "فكرني" to Kind.REMIND,
            "دفعت" to Kind.EXPENSE
        )
        for ((sentence, want) in half) {
            val step = read(sentence)
            assertEquals("«$sentence» should be read as $want", want, step.kind)
            assertEquals("«$sentence» must not invent a target it never heard", "", step.target)
            assertTrue("«$sentence» must be known, so it asks instead of going to the model", step.known)
            assertNotNull("«$sentence» must produce one clear question", Egyptian.guess(sentence))
        }
    }

    // ---- one sentence, three things ------------------------------------------

    /**
     * One breath, three actions. They come back as three steps in the order he said them, and
     * [Egyptian.isMulti] says they run one after another instead of as one confused command.
     */
    @Test
    fun threeThingsInOneSentenceComeBackAsThreeStepsInHisOrder() {
        val sentence = "افتح واتساب وبعدين دوس على البحث واكتب مرحبا"
        val plan = Egyptian.plan(sentence)
        plan.forEach { show(sentence, it) }
        assertEquals("the sentence holds three things", 3, plan.size)
        assertEquals(
            "the steps must keep his order",
            listOf(Kind.OPEN_APP, Kind.TAP, Kind.TYPE),
            plan.map { it.kind }
        )
        assertEquals("the app he named", "واتساب", plan[0].target)
        assertEquals("the thing he pointed at", "البحث", plan[1].target)
        assertEquals("the words he wanted typed", "مرحبا", plan[2].extra)
        assertTrue("three known steps run in order", Egyptian.isMulti(sentence))
    }

    /** The same three things without a «و» in front of each verb: «انزل واقرا الشاشة وارجع». */
    @Test
    fun movingAroundTheScreenAlsoComesBackInOrder() {
        val sentence = "انزل واقرا الشاشة وارجع"
        val plan = Egyptian.plan(sentence)
        plan.forEach { show(sentence, it) }
        assertEquals(
            listOf(Kind.SCROLL_DOWN, Kind.READ_SCREEN, Kind.BACK),
            plan.map { it.kind }
        )
        assertTrue(Egyptian.isMulti(sentence))
    }

    /** Two things is still a plan, and the «و» stuck to the second verb splits it. */
    @Test
    fun twoThingsSplitOnTheStuckAnd() {
        val sentence = "شغل يوتيوب وبعدين نزل الصوت"
        val clauses = Egyptian.clauses(sentence)
        assertEquals("two things, two clauses: $clauses", 2, clauses.size)
        assertEquals(Kind.OPEN_APP, read(clauses[0]).kind)
        assertEquals("يوتيوب", read(clauses[0]).target)
    }

    // ---- the numbers he says out loud ---------------------------------------

    /**
     * The recogniser almost never writes digits, so «مية وخمسين ألف» has to add up to 150000
     * before anything can be recorded. A wrong number here is money recorded wrong.
     */
    @Test
    fun theMoneyHeSaysAddsUp() {
        val cases = listOf(
            "مية وخمسين" to 150,
            "مية وخمسين ألف" to 150000,
            "خمسة وسبعين ألف" to 75000,
            "ألفين وخمسمية" to 2500,
            "تلتمية" to 300,
            "ميتين وخمسين" to 250,
            "ألف" to 1000
        )
        for ((words, want) in cases) {
            val got = Numbers.toInt(words)
            println("NABD-NUMBER «$words» → $got")
            assertEquals("«$words» must be $want", want, got)
        }
        assertEquals(
            "the amount is read out of the whole sentence, not a cleaned-up copy of it",
            150000,
            Numbers.toInt("دفعت مية وخمسين ألف جنيه عربية")
        )
        assertEquals(null, Numbers.toInt("دفعت قهوة"))
    }

    /** And the reply says it back the way he would say it, not as six digits. */
    @Test
    fun theAnswerSaysTheNumberInWords() {
        assertEquals("مية وخمسين ألف", Speech.words(150000))
        assertEquals("خمسة وسبعين ألف", Speech.words(75000))
        assertEquals("مصروف مية وخمسين ألف ج.م", Speech.spoken("مصروف 150000 ج.م"))
    }

    // ---- a correction -------------------------------------------------------

    /**
     * «لأ مش كده» and «قصدي بكرة» are not commands to throw away: they are him fixing the last
     * one. The app has to see the correction and keep the words that came after it.
     */
    @Test
    fun aCorrectionIsReadAsACorrection() {
        for (sentence in listOf("لأ مش كده", "قصدي بكرة", "لأ بكرة الساعة عشر")) {
            assertEquals("«$sentence» is a correction", Kind.CORRECTION, read(sentence).kind)
        }
        assertEquals("the part he corrected to", "بكرة", read("قصدي بكرة").target)
    }

    // ---- the seven that used to be misread, now the contract ----------------

    /**
     * These seven were wrong on 2026-12-30 and were pinned as gaps; the brain fixed them in
     * 630ed50. They are here now, so a change that breaks one of them says so instead of
     * quietly sending him back to a sentence that used to work.
     */
    @Test
    fun theSentencesThatUsedToBeMisreadStayFixed() {
        val sentence = "افتح واتساب وابعت رسالة لروري اني جاي"
        val plan = Egyptian.plan(sentence)
        plan.forEach { show(sentence, it) }
        assertEquals("two steps, in his order", 2, plan.size)
        assertEquals(Kind.OPEN_APP, plan[0].kind)
        assertEquals("واتساب", plan[0].target)
        assertEquals("the message is its own step", Kind.SEND, plan[1].kind)
        assertEquals("روري", plan[1].target)

        assertEquals("it turns the volume down, it does not scroll", Kind.VOLUME_DOWN, read("نزل الصوت").kind)
        assertEquals("the home screen is a place, not an app", Kind.HOME, read("روح للرئيسية").kind)
        assertEquals(Kind.RECENTS, read("افتح التطبيقات الأخيرة").kind)
        assertEquals("money in, said in words", Kind.INCOME, read("قبضت خمسة آلاف جنيه").kind)
        assertEquals("«عشر دقايق» is a countdown", Kind.TIMER, read("بعد عشر دقايق نبهني").kind)
        assertEquals(Kind.REPEAT, read("قولها تاني").kind)
        assertEquals("and the number it was missing", 10, Numbers.toInt("عشر"))
    }

    // ---- the trap that already bit him --------------------------------------

    /**
     * «الإعدادات» contains «عداد». Opening Settings must never turn into a question about a
     * timer: this is the bug that made «افتح الإعدادات» ask how long the timer should be.
     */
    @Test
    fun settingsIsNotATimer() {
        val open = read("افتح الإعدادات")
        assertNotEquals("«افتح الإعدادات» is not a timer", Kind.TIMER, open.kind)
        assertEquals("it opens the app", Kind.OPEN_APP, open.kind)
        assertEquals("الإعدادات", open.target)

        val screen = read("افتح الإعدادات على الواي فاي")
        assertEquals("two parts: the app and the screen inside it", Kind.OPEN_SCREEN, screen.kind)
        assertEquals("الإعدادات", screen.target)
        assertEquals("الواي فاي", screen.extra)
    }

    /** A screen he names on its own is a place, not an app called «الواي فاي». */
    @Test
    fun aSettingsScreenOnItsOwnIsAPlace() {
        val step = read("الواي فاي")
        assertEquals(Kind.OPEN_SCREEN, step.kind)
        assertNotNull(SettingsScreens.find("الواي فاي"))
    }

    // ---- the same word however the recogniser writes it ---------------------

    /** «الإعدادات» / «الاعدادات» / «اعدادات» are one word, and the folding has to see that. */
    @Test
    fun theSameWordWhateverTheRecogniserWrites() {
        val forms = listOf("الإعدادات", "الاعدادات", "اعدادات", "الاعدادات ", "الإعدادات".uppercase())
        val folded = forms.map { Egyptian.foldWord(it) }.toSet()
        println("NABD-FOLD " + forms.joinToString(" | ") + " → " + folded)
        assertEquals("one word, one folding: $folded", 1, folded.size)
        assertEquals(
            "«مؤقت» and «موقت» are the same word to him",
            Egyptian.foldWord("مؤقت"),
            Egyptian.foldWord("موقت")
        )
        assertEquals("a word with the article and without it", Egyptian.foldWord("الواي"), "واي")
    }
}
