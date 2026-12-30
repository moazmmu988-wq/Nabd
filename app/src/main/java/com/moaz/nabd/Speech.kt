package com.moaz.nabd

import android.content.Context

/**
 * What نَبْض says out loud.
 *
 * The first job is the one it has always had: digits read badly in Arabic speech («150» comes out
 * as a string of digits in some engines), so a number in a reply is turned into the words he would
 * say: 150 becomes «مية وخمسين».
 *
 * The rest is his list, items 36, 37, 38, 40 and 41:
 *  - [sentences] cuts a reply into the pieces a voice can start on one at a time, so the first
 *    word is heard in about half a second instead of after the whole answer was built and
 *    converted;
 *  - [thinkingCue] is the short thing said while it is working instead of silence;
 *  - [noNetwork] is the plain sentence for when the network is gone, instead of a silent failure;
 *  - [VoiceSettings] is the speed and the pitch he picks, instead of one fixed voice;
 *  - [LastReply] keeps the last answer on the phone, so «قولها تاني» is answered from the device
 *    and never asks the model again.
 *
 * Nothing here touches the microphone, the speaker or the model: it is text in, text out, so it
 * can be read and tested without a phone.
 */
object Speech {

    // ---- numbers ---------------------------------------------------------

    private val UNITS = arrayOf(
        "صفر", "واحد", "اتنين", "تلاتة", "اربعة", "خمسة", "ستة", "سبعة", "تمانية", "تسعة",
        "عشرة", "حداشر", "اتناشر", "تلاتاشر", "اربعتاشر", "خمستاشر", "ستاشر", "سبعتاشر",
        "تمنتاشر", "تسعتاشر"
    )
    private val TENS = arrayOf("", "", "عشرين", "تلاتين", "اربعين", "خمسين", "ستين", "سبعين", "تمانين", "تسعين")
    private val HUNDREDS = arrayOf("", "مية", "ميتين", "تلتمية", "ربعمية", "خمسمية", "ستمية", "سبعمية", "تمنمية", "تسعمية")

    /** 0..999999 in the Egyptian way. */
    fun words(n: Int): String {
        if (n == 0) return UNITS[0]
        if (n < 0) return "سالب " + words(-n)
        val parts = ArrayList<String>()
        val thousands = n / 1000
        val rest = n % 1000
        if (thousands > 0) {
            parts.add(
                when {
                    thousands == 1 -> "ألف"
                    thousands == 2 -> "ألفين"
                    thousands < 11 -> words(thousands) + " آلاف"
                    else -> words(thousands) + " ألف"
                }
            )
        }
        if (rest > 0) {
            val h = rest / 100
            val t = rest % 100
            if (h > 0) parts.add(HUNDREDS[h])
            if (t > 0) {
                parts.add(
                    when {
                        t < 20 -> UNITS[t]
                        t % 10 == 0 -> TENS[t / 10]
                        else -> UNITS[t % 10] + " و" + TENS[t / 10]
                    }
                )
            }
        }
        return parts.joinToString(" و")
    }

    /** Every run of digits in the reply becomes words; everything else is left alone. */
    fun spoken(text: String): String {
        if (text.none { it.isDigit() }) return text
        return Regex("\\d+").replace(text) { m ->
            val v = m.value.toIntOrNull()
            if (v == null || m.value.length > 6) m.value else words(v)
        }
    }

    // ---- the reply, in pieces the voice can start on (his item 36) --------

    /** What ends a piece: a full stop, a question, an exclamation, a semicolon, a newline. */
    private const val HARD_ENDERS = "\u061F!?\u061B\u2026\n"

    /** The first piece is kept short on purpose: it is the one he hears while the rest is built. */
    private const val FIRST_PIECE = 60

    /** After that a piece may be a full sentence, but never longer than this. */
    private const val PIECE = 90

    /** No piece is cut so short that it stops being a phrase. */
    private const val MIN_CUT = 20

    /** Where a long piece with no full stop may be cut without landing in the middle of a word. */
    private const val SOFT_BREAKS = "\u060C,:;"

    /**
     * The reply cut into pieces, each already turned into spoken words.
     *
     * A dot inside a word («ج.م») or between digits («٣.٥») is not an end of a sentence: only a
     * dot followed by a space or by nothing is. A sentence that runs too long is cut at its last
     * comma, and only then at its last space, so no piece starts mid-word and no character is
     * dropped on the way: the delimiter stays at the end of the piece it belongs to.
     */
    fun sentences(reply: String): List<String> {
        val clean = reply
            .replace(Regex("[\\t\\n\\r\\u0000-\\u001F]"), " ")
            .trim()
        if (clean.isEmpty()) return emptyList()

        val out = ArrayList<String>()
        val piece = StringBuilder()

        /** Keeps a piece only when it has something to say: a lone «؟» is not spoken. */
        fun keep(candidate: String) {
            val t = candidate.trim().trim(',', '\u060C', ':', ';', '-').trim()
            if (t.isNotEmpty() && t.any { it.isLetterOrDigit() }) out.add(spoken(t))
        }

        fun flush() {
            keep(piece.toString())
            piece.setLength(0)
        }

        /** The last place in [from] back to [MIN_CUT] where a piece can end without breaking a word. */
        fun lastCut(from: Int): Int {
            var i = from
            while (i >= MIN_CUT) {
                if (piece[i] in SOFT_BREAKS) return i
                i--
            }
            i = from
            while (i >= MIN_CUT) {
                if (piece[i] == ' ') return i
                i--
            }
            return -1
        }

        var i = 0
        while (i < clean.length) {
            val c = clean[i]
            piece.append(c)
            if (c in HARD_ENDERS || (c == '.' && endsWithDot(clean, i))) {
                flush()
                i++
                continue
            }
            val ceiling = if (out.isEmpty()) FIRST_PIECE else PIECE
            if (piece.length >= ceiling) {
                val cut = lastCut(piece.length - 2)
                if (cut >= 0) {
                    val head = piece.substring(0, cut + 1)
                    val tail = piece.substring(cut + 1)
                    piece.setLength(0)
                    piece.append(tail)
                    keep(head)
                } else if (piece.length > PIECE * 2) {
                    // A single unbroken run longer than two pieces: cut it where it has to be cut.
                    val head = piece.substring(0, ceiling)
                    val tail = piece.substring(ceiling)
                    piece.setLength(0)
                    piece.append(tail)
                    keep(head)
                }
            }
            i++
        }
        flush()
        return out
    }

    /** A dot ends a sentence only when a space or the end of the reply follows it. */
    private fun endsWithDot(text: String, at: Int): Boolean {
        val next = text.getOrNull(at + 1) ?: return true
        return next.isWhitespace() || next == '"' || next == '\u201D' || next == ')' || next == ']'
    }

    /** The piece to start speaking first, or an empty string when there is nothing to say. */
    fun firstSentence(reply: String): String = sentences(reply).firstOrNull().orEmpty()

    // ---- while it is thinking (his item 37) -------------------------------

    /**
     * Said, or shown in the bubble, the moment a command is taken and before the answer exists.
     * One short line on purpose: it must not compete with the answer that follows it.
     */
    const val THINKING_CUE = "ثانية واحدة…"

    fun thinkingCue(): String = THINKING_CUE

    // ---- when there is no network (his item 38) ---------------------------

    /**
     * What he hears instead of silence when the phone has no connection and the thing he asked
     * for needed one. The commands that run on the device itself (a timer, a reminder, an
     * expense, the battery, opening an app) never reach this line.
     */
    const val NO_NETWORK = "مفيش نت دلوقتي، والحاجة دي محتاجة نت. الشبكة لما ترجع أنا جاهز."

    fun noNetwork(): String = NO_NETWORK

    // ---- the last answer, said again (his item 41) -----------------------

    /** The ways he asks for the last answer again. Compared after [flat], so spelling is free. */
    private val REPLAY_PHRASES = setOf(
        "قولها تاني", "قول تاني", "قولها كمان مره", "قولها ليا تاني", "قوليها تاني",
        "كرر", "كررها", "كرر الكلام", "كرر اخر حاجه", "كرر اخر حاجه قولتها",
        "عيد", "عيدها", "عيد الكلام", "اسمعهاني", "سمعهاني", "تاني", "تاني كمان مره"
    )

    /** The first words that can only mean «say that again». */
    private val REPLAY_OPENERS = setOf("قولها", "قوليها", "كرر", "كررها", "عيد", "عيدها", "اسمعهاني", "سمعهاني")

    /** Egyptian speech folded down to something comparable: no diacritics, no punctuation. */
    private fun flat(text: String): String = text
        .replace(Regex("[\\u064B-\\u065F\\u0670\\u0640]"), "")
        .replace(Regex("[إأآٱ]"), "ا")
        .replace(Regex("ى"), "ي")
        .replace(Regex("ة"), "ه")
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .trim()
        .lowercase()

    /**
     * True when what he said is a request to hear the last answer again, and nothing else.
     * It is checked before the model is asked, so saying it again costs no quota and no wait.
     */
    fun isReplayRequest(text: String): Boolean {
        val f = flat(text)
        if (f.isEmpty()) return false
        if (f in REPLAY_PHRASES) return true
        val words = f.split(' ')
        if (words.isEmpty() || words.size > 5) return false
        if (words.first() !in REPLAY_OPENERS) return false
        return f.contains("تاني") || f.contains("كمان مره") || words.size <= 2
    }
}

/**
 * The voice he hears: how fast and how deep, chosen by him and remembered (his item 40).
 *
 * The defaults are exactly the numbers the speaker used before this existed, so nothing changes
 * until he picks something. The range is kept narrow on purpose: below it the device engine
 * starts to slur, above it the Gemini voice stops sounding like a man.
 */
class VoiceSettings(ctx: Context) {

    private val prefs = ctx.getSharedPreferences("nabd", Context.MODE_PRIVATE)

    var pitch: Float
        get() = prefs.getFloat(KEY_PITCH, DEFAULT_PITCH).coerceIn(MIN_PITCH, MAX_PITCH)
        set(value) = prefs.edit().putFloat(KEY_PITCH, value.coerceIn(MIN_PITCH, MAX_PITCH)).apply()

    var rate: Float
        get() = prefs.getFloat(KEY_RATE, DEFAULT_RATE).coerceIn(MIN_RATE, MAX_RATE)
        set(value) = prefs.edit().putFloat(KEY_RATE, value.coerceIn(MIN_RATE, MAX_RATE)).apply()

    /** The four voices he can pick between, in the order they are shown. */
    enum class Preset(val label: String, val pitch: Float, val rate: Float) {
        DEEPEST("أعمق وأتقل", 0.60f, 0.85f),
        AS_IT_IS("زي ما هو", 0.68f, 0.90f),
        NATURAL("طبيعي", 0.85f, 1.00f),
        FASTER("أسرع شوية", 0.68f, 1.12f)
    }

    fun apply(preset: Preset) {
        pitch = preset.pitch
        rate = preset.rate
    }

    /** The preset that matches what is stored, or null when he moved the two values himself. */
    fun preset(): Preset? = Preset.values().firstOrNull {
        kotlin.math.abs(it.pitch - pitch) < 0.005f && kotlin.math.abs(it.rate - rate) < 0.005f
    }

    fun reset() {
        prefs.edit().remove(KEY_PITCH).remove(KEY_RATE).apply()
    }

    companion object {
        /** The numbers the speaker used before he could choose, so the default is no change. */
        const val DEFAULT_PITCH = 0.68f
        const val DEFAULT_RATE = 0.90f
        const val MIN_PITCH = 0.50f
        const val MAX_PITCH = 1.20f
        const val MIN_RATE = 0.70f
        const val MAX_RATE = 1.40f

        private const val KEY_PITCH = "voice_pitch"
        private const val KEY_RATE = "voice_rate"
    }
}

/**
 * The last thing نَبْض said, kept on the phone (his item 41).
 *
 * «قولها تاني» is answered from here: no request to the model, no wait, and it still works with
 * no network. Only the spoken answer is kept, never the command, and it is replaced the next
 * time it says anything.
 */
class LastReply(ctx: Context) {

    private val prefs = ctx.getSharedPreferences("nabd", Context.MODE_PRIVATE)

    fun remember(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        prefs.edit()
            .putString(KEY_TEXT, clean.take(MAX_CHARS))
            .putLong(KEY_AT, System.currentTimeMillis())
            .apply()
    }

    /** The last answer, whatever its age, or null when it has not said anything yet. */
    fun text(): String? = prefs.getString(KEY_TEXT, null)?.takeIf { it.isNotBlank() }

    /** The last answer when it is recent enough to still be the one he means. */
    fun fresh(maxAgeMs: Long = 30 * 60_000L): String? {
        val t = text() ?: return null
        val at = prefs.getLong(KEY_AT, 0L)
        return if (at > 0L && System.currentTimeMillis() - at <= maxAgeMs) t else null
    }

    fun ageMs(): Long {
        val at = prefs.getLong(KEY_AT, 0L)
        return if (at <= 0L) -1L else System.currentTimeMillis() - at
    }

    fun clear() {
        prefs.edit().remove(KEY_TEXT).remove(KEY_AT).apply()
    }

    companion object {
        private const val KEY_TEXT = "last_reply"
        private const val KEY_AT = "last_reply_at"
        private const val MAX_CHARS = 4_000
    }
}
