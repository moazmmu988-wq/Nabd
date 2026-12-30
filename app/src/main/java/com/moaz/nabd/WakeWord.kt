package com.moaz.nabd

/**
 * The phrase that wakes the floating orb. The recogniser never spells «يا نبض» the same way
 * twice, so matching happens on a stripped, normalised copy: no diacritics, no punctuation,
 * alef/ya/ta-marbuta folded, spaces removed.
 *
 * His item 39: «نبض» on its own should need the «يا» he actually says, or the short tone that
 * says the microphone is open, so a sentence that happens to begin with the name stops opening
 * the microphone by itself.
 *
 * That change is built and it is one line away, but it is not switched on yet. [matches] still
 * lets a bare «نبض» wake it, exactly as before, because the tap-and-tone half lives in
 * OverlayService and is not written. Flipping [matches]'s `allowBare` to false is the whole
 * change, and it should be flipped the moment the overlay can pass the confirmation, never
 * before: a build where the orb stops answering to its own name is worse than the false
 * wake-ups. [isBare] is here so the overlay can tell the two cases apart when that lands.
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
     * [allowBare] is true today, which is the behaviour the app already has: «نبض» on its own
     * wakes it. Set it to false and a bare name needs the confirmation the overlay passes after
     * a tap or the tone. A phrase that only mentions the name mid-sentence never matches either
     * way.
     */
    fun matches(raw: String, allowBare: Boolean = true): Boolean {
        val n = normalize(raw)
        if (n.isEmpty()) return false
        if (withYa(n)) return true
        return allowBare && bare(n)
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
