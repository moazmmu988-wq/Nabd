package com.moaz.nabd

/**
 * The phrase that wakes the floating orb. The recogniser never spells «يا نبض» the same way
 * twice, so matching happens on a stripped, normalised copy: no diacritics, no punctuation,
 * alef/ya/ta-marbuta folded, spaces removed.
 *
 * His item 39: «نبض» on its own used to wake it, so any sentence that happened to begin with the
 * name opened the microphone, and a sentence about the app was taken for a command. The phrase
 * now needs the «يا» that he actually says. A bare «نبض» still counts, but only when the caller
 * says so ([matches] with bareConfirmed), which is after he taps the orb or after the short tone
 * that tells him the microphone is open. That keeps the quick way in without the false wake-ups.
 */
object WakeWord {

    private val DIACRITICS = Regex("[\\u064B-\\u065F\\u0670\\u06D6-\\u06ED\\u0640]")
    private val PUNCT = Regex("[^\\p{L}\\p{N}]+")

    fun normalize(raw: String): String = raw
        .replace(DIACRITICS, "")
        .replace(Regex("[إأآٱا]"), "ا")
        .replace(Regex("[ىي]"), "ي")
        .replace(Regex("ة"), "ه")
        .replace(PUNCT, "")
        .lowercase()

    /** «يا» in front of the name, however the recogniser attaches it: «هيا نبض» counts. */
    private fun withYa(n: String): Boolean =
        n.contains("يانبض") || n.contains("يانبظ") || n.contains("يانبد")

    /** The name alone at the very start, which is what a bare wake-up looks like. */
    private fun bare(n: String): Boolean =
        n.startsWith("نبض") || n.startsWith("نبظ") || n.startsWith("نبد")

    /**
     * True when what it heard is the wake phrase.
     *
     * [bareConfirmed] is false by default: a bare «نبض» only wakes the orb when he has just
     * tapped it or after the tone, so a sentence that starts with the name does not open the
     * microphone by itself. A phrase that merely mentions the name mid-sentence never matches.
     */
    fun matches(raw: String, bareConfirmed: Boolean = false): Boolean {
        val n = normalize(raw)
        if (n.isEmpty()) return false
        if (withYa(n)) return true
        return bareConfirmed && bare(n)
    }

    /** True when he said the name without the «يا», which is the case that needs the tone. */
    fun isBare(raw: String): Boolean {
        val n = normalize(raw)
        return n.isNotEmpty() && bare(n) && !withYa(n)
    }

    /** A command said in the same breath («يا نبض دفعت ٥٠ جنيه») keeps everything after the phrase. */
    fun command(raw: String): String {
        val clean = raw.replace(DIACRITICS, "")
        val m = Regex("[ن][ب][ضظد]").find(clean) ?: return ""
        return clean.substring(m.range.last + 1).trim().trim(',', '،', '.', '؟', '!').trim()
    }
}
