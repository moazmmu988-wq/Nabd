package com.moaz.nabd

/**
 * The phrase that wakes the floating orb. The recogniser never spells «يا نبض» the same way
 * twice, so matching happens on a stripped, normalised copy: no diacritics, no punctuation,
 * alef/ya/ta-marbuta folded, spaces removed.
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

    /** «يا نبض» in the spellings the phone's recogniser actually returns, including نبظ. */
    fun matches(raw: String): Boolean {
        val n = normalize(raw)
        if (n.contains("يانبض") || n.contains("يانبظ") || n.contains("يانبد")) return true
        if (n.startsWith("يا") && (n.contains("نبض") || n.contains("نبظ") || n.contains("نبد"))) return true
        // He also calls it by its name alone: «نبض» at the start of what he says is the wake word,
        // while a sentence that merely mentions نبض in the middle is not.
        return n.startsWith("نبض") || n.startsWith("نبظ") || n.startsWith("نبد")
    }

    /** A command said in the same breath («يا نبض دفعت ٥٠ جنيه») keeps everything after the phrase. */
    fun command(raw: String): String {
        val clean = raw.replace(DIACRITICS, "")
        val m = Regex("[ن][ب][ضظد]").find(clean) ?: return ""
        return clean.substring(m.range.last + 1).trim().trim(',', '،', '.', '؟', '!').trim()
    }
}
