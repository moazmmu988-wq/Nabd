package com.moaz.nabd

/**
 * The commands he says while نَبْض is still busy with the one before.
 *
 * He talks in bursts: «البطارية كام» then «الصوت كام» with no gap. The first version of the
 * service dropped the second one in silence and then went deaf, so the assistant both ignored
 * him and stopped listening. Nothing is dropped now: the burst is kept in order and answered as
 * soon as the turn in front of it is done.
 *
 * It is a plain object with no Android in it, so the behaviour is pinned by a test rather than
 * argued about on a phone.
 */
class CommandQueue(private val max: Int = 3) {

    private val items = ArrayDeque<String>()

    val size: Int get() = items.size
    fun isEmpty(): Boolean = items.isEmpty()

    /**
     * Takes one command said during a running turn. Returns the number now waiting, so the caller
     * can say something true about it. The oldest is dropped only when a fourth arrives - a burst
     * of ten commands should not queue for a minute.
     */
    fun offer(text: String): Int {
        val clean = text.trim()
        if (clean.isEmpty()) return items.size
        // Saying the same thing twice in one breath is one command, not two.
        if (items.lastOrNull() == clean) return items.size
        items.addLast(clean)
        while (items.size > max) items.removeFirst()
        return items.size
    }

    /** The next command to run, or null when the burst is finished. */
    fun next(): String? = items.removeFirstOrNull()

    fun clear() = items.clear()
}
