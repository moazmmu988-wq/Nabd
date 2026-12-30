package com.moaz.nabd

import com.moaz.nabd.Egyptian.Kind
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The sentences he says that نَبْض does not read correctly today, pinned by name.
 *
 * Every line here is a bug, not a preference: the sentence on the left is one معاذ says, and the
 * reading on the right is what the app has to do with it. The list is written down so that
 *
 *  - a new sentence it misreads cannot slip in quietly (it joins this list and the test fails),
 *  - a sentence it starts reading correctly cannot be fixed quietly either: this test goes red
 *    with the line to delete, so the win is recorded instead of remembered.
 *
 * Nothing in here is allowed to disappear without someone saying so in the diff.
 */
class EgyptianGapsTest {

    /** One sentence it gets wrong, what it must become, and how to tell when it has. */
    private class Gap(val sentence: String, val want: String, val holds: () -> Boolean)

    /**
     * Empty on 2026-12-30: the seven sentences that used to be here («نزل الصوت» scrolling,
     * «روح للرئيسية» opening an app, «افتح التطبيقات الأخيرة» not being RECENTS, income in
     * words, «عشر» missing from the numbers, «قولها تاني», and a WhatsApp send swallowed by a
     * two-step sentence) all read correctly now, and they moved into [EgyptianTest] as the
     * contract. A sentence goes back in here when it is found broken again.
     */
    private val gaps = listOf<Gap>()

    /**
     * The list is exact: today none of them works, and none of them is written twice. The moment
     * one does, this test fails and names the line to delete — that is the fix being written
     * down, not a test being broken.
     */
    @Test
    fun theSentencesItStillGetsWrongAreExactlyThese() {
        assertEquals("a sentence is listed twice", gaps.size, gaps.map { it.sentence }.toSet().size)

        val table = StringBuilder("NABD-GAPS\n")
        for (gap in gaps) {
            val now = Egyptian.parse(gap.sentence).kind
            table.append("  ").append(gap.sentence).append(" → ").append(now)
                .append("   must be: ").append(gap.want).append('\n')
        }
        println(table)

        val fixed = gaps.filter { it.holds() }
        assertEquals(
            "these sentences now read correctly — delete them from the gap list so the win is " +
                "recorded and this test goes back to guarding the rest:\n" +
                fixed.joinToString("\n") { "  «" + it.sentence + "» now works (" + it.want + ")" },
            emptyList<String>(),
            fixed.map { it.sentence }
        )
    }
}
