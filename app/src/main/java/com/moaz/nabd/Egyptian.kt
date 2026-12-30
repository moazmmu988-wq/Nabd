package com.moaz.nabd

/**
 * فهم الكلام المصري: الجملة الناقصة، والكلمة الغلط، والطلب الواحد بخمس صيغ.
 *
 * This file is plain Kotlin on purpose: no Android import, no phone. Everything that decides
 * *what he asked for* lives here, so it can be tested on a laptop against the sentences he
 * really says, and so the phone only has to carry out a decision that is already made.
 *
 * The answer is a [Step]: what to do, on what, and the words he used. A sentence with three
 * things in it comes back as three steps, in the order he said them.
 */
object Egyptian {

    /** Everything نَبْض can do without asking a model. */
    enum class Kind {
        OPEN_APP, OPEN_SCREEN, TAP, TYPE, SCROLL_DOWN, SCROLL_UP, BACK, READ_SCREEN, WAIT_FOR,
        TIMER, REMIND, EXPENSE, INCOME, DEBT, TASK, CALL, WHATSAPP, NOTIFS, CLEAR_NOTIFS,
        DEVICE, APPS, SCREENS,
        SPEND, MY_TASKS, DONE_TASK, REPEAT, CORRECTION, TIME_NOW,
        VOLUME_UP, VOLUME_DOWN, MUTE, MUSIC, FLASHLIGHT,
        HOME, RECENTS, SHADE, COPY, PASTE, PREFERENCE, SEND, CONFIRM, NOTIFY_ALOUD_ON, NOTIFY_ALOUD_OFF,
        TIMER_CANCEL, TIMER_LEFT, TIMER_RESUME, LOG_LAST,
        MY_MONEY,
        HELLO, THANKS, WHO_AM_I, CAPABILITY, GOODBYE,
        UNKNOWN
    }

    /**
     * One thing to do. [target] is the thing acted on («واتساب»، «الواي فاي»، «التالي»),
     * [extra] the second part when there are two («خانة البحث» → [target], «مرحبا» → [extra]),
     * [original] the clause exactly as he said it, so nothing is re-typed from a folded copy.
     */
    data class Step(
        val kind: Kind,
        val target: String = "",
        val extra: String = "",
        val original: String = ""
    ) {
        val known: Boolean get() = kind != Kind.UNKNOWN

        /** A step answered with words only: no screen, no network. */
        val spokenOnly: Boolean
            get() = kind == Kind.HELLO || kind == Kind.THANKS || kind == Kind.WHO_AM_I ||
                kind == Kind.CAPABILITY || kind == Kind.GOODBYE || kind == Kind.TIME_NOW
    }

    // ---- folding ---------------------------------------------------------

    private val DIACRITICS = Regex("[\\u064B-\\u065F\\u0670\\u0640\\u06D6-\\u06ED]")
    private val PUNCT = Regex("[^\\p{L}\\p{N}]+")

    /**
     * One word, folded: the letters he actually means, whatever the recogniser wrote.
     * «الإعدادات» «الاعدادات» «اعدادات» fold together, and so do «مؤقت/موقت», «ميعاد/معاد»,
     * and the ة/ه ending he never pronounces.
     */
    fun foldWord(word: String): String {
        val f = foldBare(word)
        // «الواي فاي» و«واي فاي»، «للرئيسية» و«الرئيسية»: the article, however he leans on it.
        return when {
            f.length > 4 && f.startsWith("لل") -> f.substring(2)
            f.length > 4 && f.startsWith("ال") -> f.substring(2)
            else -> f
        }
    }

    /** The same folding without the article rule: «الشغل» stays «الشغل», so it is a noun. */
    fun foldBare(word: String): String {
        var s = DIACRITICS.replace(word.trim(), "")
        s = s.replace('أ', 'ا').replace('إ', 'ا').replace('آ', 'ا').replace('ٱ', 'ا')
            .replace('ى', 'ي').replace('ة', 'ه').replace('ؤ', 'و').replace('ئ', 'ي')
            .replace("ء", "")
        s = PUNCT.replace(s, "")
        val out = StringBuilder()
        for (c in s) out.append(if (c in '٠'..'٩') ('0' + (c - '٠')) else c)
        return out.toString().lowercase()
    }

    /** The whole sentence, folded, for the cases where the words do not matter one by one. */
    fun fold(s: String): String =
        s.split(Regex("\\s+")).map { foldWord(it) }.filter { it.isNotEmpty() }.joinToString(" ")

    private fun foldedSet(vararg phrases: String): Set<String> = phrases.map { fold(it) }.toSet()

    /** A clause with both faces kept: the words he said and the words we match on. */
    class Clause(val original: String) {
        val raw: List<String> = original.split(Regex("\\s+")).filter { it.isNotBlank() }
        val f: List<String> = raw.map { foldWord(it) }
        /** The words before the article rule: what a verb is allowed to match against. */
        val b: List<String> = raw.map { foldBare(it) }
        val n: Int get() = f.size
        val joined: String get() = f.joinToString(" ")

        fun at(i: Int): String = if (i in f.indices) f[i] else ""
        fun has(vararg words: String): Boolean = words.any { it in f }

        /** «واي فاي» is two words but one thing, so phrases are matched on the whole clause. */
        fun hasPhrase(vararg phrases: String): Boolean {
            // The phrases are folded too, so «السجل» and «سجل» and «جرى» and «جري» all work.
            val j = joined
            return phrases.any { p -> p.isNotBlank() && j.contains(fold(p)) }
        }
        fun startsWith(vararg words: String): Boolean = n > 0 && f[0] in words

        /** A verb is matched on the word as he said it: «الشغل» is work, «شغل» is play/open. */
        fun hasVerb(vararg words: String): Boolean = words.any { it in b }
        fun startsVerb(vararg words: String): Boolean = b.isNotEmpty() && b[0] in words
        /** «يا نبض» and «صباح الخير» are two words, so the first two are checked together. */
        fun startsPair(vararg phrases: String): Boolean = n > 1 && (f[0] + " " + f[1]) in phrases
        fun restFrom(i: Int): String = raw.drop(i).joinToString(" ")
    }

    // ---- the words he uses ------------------------------------------------

    /** The verb at the front of «افتح …» and its brothers, folded. */
    private val OPEN_VERBS = setOf(
        "افتح", "افتحلي", "افتحلى", "افتحه", "افتحها", "فتح", "فتحلي",
        "شغل", "شغلي", "شغللي", "شغللى", "شغله",
        "ادخل", "دخل", "دخلني", "دخلنى", "دخله",
        "روح", "روحلي", "روحي", "وديني", "ودينى", "خدني", "خدنى",
        "هاتلي", "هاتلى", "هات", "جيب", "جيبلي",
        "يلا", "تعالي", "تعالى", "انقلني", "انقلنى"
    )

    /** Verbs that mean «دوس على». */
    private val TAP_VERBS = setOf(
        "دوس", "دوسي", "دوسه", "اضغط", "اضغطي", "اضغطه", "المس", "المسي",
        "اختار", "اختاري", "انقر", "كليك", "اضرب", "علم", "حدد"
    )

    /** Verbs that mean «اكتب». */
    private val TYPE_VERBS = setOf(
        "اكتب", "اكتبي", "اكتبلي", "كتب", "كتبلي", "املا", "املالي", "سجل", "سجلي",
        "اكتبه", "اكتبها"
    )

    private val DOWN_WORDS = setOf("انزل", "نزل", "انزلي", "نزلي", "تحت", "سكرول", "اسكرول")
    private val UP_WORDS = setOf("اطلع", "طلع", "اطلعي", "فوق")
    private val BACK_WORDS = setOf("ارجع", "رجوع", "ارجعي", "ورا", "لورا", "رجع", "اخرج", "خروج")
    private val WAIT_WORDS = setOf("استني", "استنى", "استنا", "انتظر", "انتظري")

    private val TIMER_WORDS = setOf("تايمر", "تيمر", "مؤقت", "موقت", "عاير", "عداد")
    private val REMIND_WORDS = setOf(
        "فكرني", "فكرنى", "ذكرني", "ذكرنى", "افتكرني", "معاد", "ميعاد", "تذكير", "نبهني", "نبهنى"
    )
    private val EXPENSE_WORDS = setOf("دفعت", "صرفت", "اشتريت", "حسبت", "دفع", "صرف", "كلفني", "كلفنى")
    private val TASK_WORDS = setOf("مهمه", "تاسك", "task")
    private val TASK_STARTERS = setOf("ضيف", "ضيفلي", "ضيفلى")
    private val CALL_WORDS = setOf("اتصل", "اتصلي", "كلم", "كلمي", "رن", "اتصال", "اكلم")
    /** Money coming in, which used to be recorded as money going out. */
    private val INCOME_WORDS = setOf(
        "قبضت", "كسبت", "استلمت", "دخلني", "مرتب", "المرتب", "راتب", "ايراد", "دخللي"
    )
    private val DEBT_WORDS = setOf("استلفت", "سلفت", "مديون", "عليا", "دين", "قرض")
    private val SPEND_WORDS = setOf("صرفت", "دفعت", "خرج", "مصروف", "مصاريف")
    private val DONE_WORDS = setOf("خلصت", "كملت", "انجزت", "عملت")
    private val REPEAT_WORDS = foldedSet(
        "كرر", "كررها", "كرري", "كررلي", "تاني", "اعملها تاني", "نفس الحاجه",
        "قولها تاني", "قوله تاني", "عيدها", "عيد", "قول تاني", "كرر تاني"
    )
    private val CORRECTION_WORDS = setOf("لا", "لأ", "لاء", "قصدي", "قصدت", "غلط", "مش")
    private val LOUDER = setOf("علي", "كبر", "ارفع", "زود")
    private val SOFTER = setOf("وطي", "صغر", "اخفض", "قلل", "نزل", "انزل", "نزلي")
    private val SILENT = setOf("اكتم", "اسكت", "صامت", "mute", "اقفل", "اقفلي")
    private val MUSIC_WORDS = setOf("موسيقي", "اغاني", "اغنيه", "اغنية", "الاغاني", "الموسيقي")
    private val LIGHT_WORDS = setOf("كشاف", "الكشاف", "فلاش", "النور", "التورش")
    private val HOME_WORDS = setOf(
        "رييسيه", "رئيسيه", "رئيسية", "هوم", "home", "بدايه", "الرئيسيه", "الرئيسية"
    )
    private val RECENTS_WORDS = setOf("اخيره", "اخيرة", "ريكيتس", "recent", "recents", "الاخيره")
    private val SHADE_WORDS = setOf("لوحه", "لوحة", "الشيد", "shade")
    private val WHATSAPP_WORDS = setOf("واتساب", "واتس", "whatsapp", "وتساب")
    private val SEND_WORDS = setOf("ابعت", "ابعتها", "رساله", "شات", "قول")
    private val CONFIRM_WORDS = foldedSet("اكد", "أكد", "ابعتها", "ايوه ابعت", "تمام ابعت", "اكد الارسال", "ابعت")
    private val DEVICE_WORDS = setOf(
        "بطاريه", "شحن", "نت", "النت", "انترنت", "وايفاي", "شبكه", "صوت", "مايك"
    )

    /** «وريني الشاشة» / «الشاشة فيها إيه»: reading, not opening. */
    private val READ_WORDS = setOf(
        "اقرا", "اقرالي", "شايف", "شايفه", "وريني", "ورينى", "قوليلي", "قوللى"
    )

    /** The words he calls a box on the screen. */
    private val FIELD_WORDS = setOf(
        "بحث", "خانه", "مربع", "رساله", "شات", "اسم", "رقم", "ايميل", "باسورد",
        "تعليق", "ملاحظه", "كلمه", "خانة"
    )

    /** The questions that make a device word a question and not the name of a screen. */
    private val ASKING = setOf(
        "كام", "فيه", "عندي", "شغال", "مكتوم", "واطي", "عالي", "حاله", "اخبار",
        "قد", "ايه", "بكام", "نسبه", "شويه", "لسه", "شغاله", "مقفول"
    )

    private val GREETING = foldedSet(
        "السلام عليكم", "سلام عليكم", "صباح الخير", "صباح الفل", "مساء الخير", "مساء الفل",
        "ازيك", "اهلا", "مرحبا", "هاي", "hello", "hi", "يا نبض", "نبض", "صباحو"
    )
    private val THANKS = foldedSet(
        "شكرا", "تسلم", "تسلمي", "برافو", "تسلم ايدك", "thanks", "thank you", "ميرسي"
    )
    private val WHO = foldedSet("انت مين", "مين انت", "اسمك ايه", "انت ايه")
    private val CAPABILITY = foldedSet(
        "تقدر تعمل ايه", "بتعرف تعمل ايه", "ممكن تعمل ايه", "ايه قدراتك", "تعمل ايه", "بتعرف ايه"
    )
    private val BYE = foldedSet("سلام", "باي", "تصبح على خير", "bye", "goodbye")

    /** The pieces that only glue a sentence together. */
    /** Words that belong to talking, never to the name of an app. */
    private val CHAT_WORDS = setOf("اشوف", "أشوف", "شوف", "بص", "بقي", "بقى", "تاني", "دلوقتي", "كمان")

    private val FILLER = setOf(
        "لي", "لى", "لو", "بس", "كده", "كدا", "بقي", "بقى", "يا", "من", "على", "علي",
        "في", "ف", "الى", "الي", "ل", "عن", "مع", "دلوقتي", "الان", "هو", "هي",
        "تطبيق", "برنامج", "ابل", "app", "عايز", "عاوز", "ممكن", "بينا", "لو سمحت"
    )

    /** Separators between two things he wants in one breath. */
    private val SEPARATORS = setOf("و", "وبعدين", "بعدين", "ثم", "كمان", "وبعد", "بعدها")

    // ---- splitting one sentence into the things in it ---------------------

    /**
     * The sentence cut where he paused or said «و». A «و» inside a word («مية وخمسين»، «ورا»)
     * is part of that word: it only splits when what follows it is a verb it knows.
     */
    fun clauses(sentence: String): List<String> {
        val tokens = sentence.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (tokens.isEmpty()) return emptyList()
        val out = ArrayList<String>()
        var current = ArrayList<String>()
        var i = 0
        fun flush() {
            if (current.isNotEmpty()) out.add(current.joinToString(" "))
            current = ArrayList()
        }
        while (i < tokens.size) {
            val t = tokens[i]
            val ft = foldWord(t)
            val comma = t.endsWith("،") || t.endsWith(",") || t.endsWith(".") || t.endsWith("؟")
            if (ft in SEPARATORS) { flush(); i++; continue }
            if (ft == "بعد" && i + 1 < tokens.size && foldWord(tokens[i + 1]) in setOf("كده", "كدا")) {
                flush(); i += 2; continue
            }
            // «افتح واتساب وروح للفيس»: the «و» is stuck to the verb that follows it.
            if (ft.length > 2 && ft.startsWith("و") && isVerb(ft.substring(1))) {
                flush()
                current.add(t.substring(1))
                if (comma) flush()
                i++
                continue
            }
            current.add(t)
            if (comma) flush()
            i++
        }
        flush()
        return out
    }

    /** A word that starts something, used to find the «و» that joins two commands. */
    fun isVerb(word: String): Boolean = word in OPEN_VERBS || word in TAP_VERBS || word in TYPE_VERBS ||
        word in DOWN_WORDS || word in UP_WORDS || word in BACK_WORDS || word in WAIT_WORDS ||
        word in TIMER_WORDS || word in REMIND_WORDS || word in EXPENSE_WORDS || word in TASK_WORDS ||
        word in CALL_WORDS || word in READ_WORDS || word in TASK_STARTERS ||
        word == "ابعت" || word == "ابعتها" || word == "قولها"

    /** Every known thing in the sentence, in the order he said them. */
    fun plan(sentence: String, knows: (String) -> Boolean = { false }): List<Step> =
        clauses(sentence).map { parse(it, knows) }.filter { it.known }

    /**
     * True when the sentence holds more than one thing to do and every one of them is known,
     * which is the only case where they run one after another instead of as one command.
     */
    fun isMulti(sentence: String, knows: (String) -> Boolean = { false }): Boolean {
        val parts = clauses(sentence)
        if (parts.size < 2) return false
        return parts.all { parse(it, knows).known }
    }

    // ---- one clause → one thing to do -------------------------------------

    /**
     * What this clause asks for. [knows] answers «is this a real app name?» so that a bare
     * «واتساب» opens it while a bare «فرنسا» is left as a question. Never invents a target:
     * [Kind.UNKNOWN] when the words do not add up to something it can do.
     */
    /**
     * What is left of a reminder once the asking and the time are gone: «فكرني بكرة الساعة 9
     * أجيب دوا» leaves «أجيب دوا». Empty means the sentence was nothing but a time, and the
     * caller asks what it is about instead of storing «نبهني بعد ساعة» as the reminder itself.
     */
    fun reminderSubject(text: String): String = text
        .replace(Regex("فكرني|فكّرني|ذكرني|نبهني|نبهنى|افتكرني|تذكير|ذكرنى|فكرنى"), " ")
        .replace(Regex("بعد بكرة|بكرة|بكره|النهاردة|انهارده|اليوم|الليلة|الليله"), " ")
        .replace(Regex("الساعة\\s*\\d{1,2}(:\\d{1,2})?|الساعه\\s*\\d{1,2}(:\\d{1,2})?"), " ")
        .replace(Regex("الصبح|صباحا|بالليل|مساء|العصر|المغرب|بعد الضهر"), " ")
        .replace(Regex("بعد\\s+\\S+"), " ")
        .replace(
            Regex(
                "نص ساعة|نص ساعه|ربع ساعة|ربع ساعه|ساعة|ساعه|دقيقة|دقيقه|دقايق|دقائق|ثانية|ثواني"
            ), " "
        )
        .replace(Regex("(?<![\\p{L}])(في|ف|على|علي|من|الساعة|الساعه)(?![\\p{L}])"), " ")
        .replace(Regex("\\d+"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()

    /**
     * The clock reading in a sentence: «الساعة 9»، «9:30»، «الساعة 9 ونص بالليل».
     *
     * Null when nothing was said about the hour, and null as well when the hour cannot exist:
     * «الساعة 25» used to be quietly clamped to 11pm, which is a reminder he never gets.
     */
    fun clockTime(text: String): Pair<Int, Int>? {
        var hour = -1
        var minute = 0
        Regex("الساعة\\s*(\\d{1,2})(?::(\\d{1,2}))?").find(text)?.let {
            hour = it.groupValues[1].toInt()
            if (it.groupValues[2].isNotEmpty()) minute = it.groupValues[2].toInt()
        } ?: Regex("(\\d{1,2}):(\\d{2})").find(text)?.let {
            hour = it.groupValues[1].toInt()
            minute = it.groupValues[2].toInt()
        } ?: Regex("(?:الساعة|الساعه)\\s*(\\d{1,2})").find(text)?.let {
            hour = it.groupValues[1].toInt()
        }
        if (hour < 0) return null
        if (hour > 23 || minute > 59) return null
        if (Regex("بالليل|مساء|العصر|المغرب|بعد الضهر").containsMatchIn(text) && hour < 12) hour += 12
        if (Regex("الصبح|صباح|الفجر").containsMatchIn(text) && hour == 12) hour = 0
        if (Regex("ونص|و نص").containsMatchIn(text)) minute = 30
        if (Regex("الا ربع|إلا ربع").containsMatchIn(text)) {
            hour = if (hour == 0) 23 else hour - 1
            minute = 45
        }
        return hour to minute
    }

    fun parse(clause: String, knows: (String) -> Boolean = { false }): Step {
        val c = Clause(clause)
        if (c.n == 0) return Step(Kind.UNKNOWN, original = clause)
        val joined = c.joined

        // ---- talk that needs no phone and no model ----
        if (joined in GREETING || c.startsPair(*GREETING.toTypedArray()) || (c.n == 1 && c.f[0] in GREETING)) {
            return Step(Kind.HELLO, original = clause)
        }
        if (joined in THANKS || c.startsPair(*THANKS.toTypedArray()) || (c.n == 1 && c.f[0] in THANKS)) {
            return Step(Kind.THANKS, original = clause)
        }
        if (joined in WHO || (c.n >= 2 && c.f[0] == "انت" && c.f[1] in setOf("مين", "ايه"))) {
            return Step(Kind.WHO_AM_I, original = clause)
        }
        if (joined in CAPABILITY || (c.has("تقدر", "بتعرف", "ممكن") && c.has("تعمل", "اعمل", "بتعمل"))) {
            return Step(Kind.CAPABILITY, original = clause)
        }
        if (c.n == 1 && c.f[0] in BYE) return Step(Kind.GOODBYE, original = clause)

        // ---- the three keys he presses himself ----
        if (c.hasPhrase("لوحه الاشعارات", "لوحة الإشعارات", "لوحه اشعارات", "نزل الاشعارات", "شريط الاشعارات") ||
            (c.has(*SHADE_WORDS.toTypedArray()) && c.has("اشعارات"))
        ) {
            return Step(Kind.SHADE, original = clause)
        }
        if (c.has(*RECENTS_WORDS.toTypedArray()) && c.has("تطبيقات", "برامج", "شاشه", "المفتوحه")) {
            return Step(Kind.RECENTS, original = clause)
        }
        // «روح للرئيسية» و«الرئيسية»: the home key, whatever verb is in front of it.
        if (c.has(*HOME_WORDS.toTypedArray()) && c.n <= 4 && !c.has(*WHATSAPP_WORDS.toTypedArray())) {
            return Step(Kind.HOME, original = clause)
        }

        // ---- what actually happened, from the on-phone log ----
        if (c.hasPhrase("ايه اللي حصل", "اخر حاجه حصلت", "السجل", "اللوج", "ايه اللي جرى") ||
            (c.has("حصل") && c.has("ايه", "اخر"))
        ) {
            return Step(Kind.LOG_LAST, original = clause)
        }

        // ---- reading them out loud, which he has to ask for ----
        if (c.has("اشعارات") &&
            c.has("اقرا", "اقرالي", "تقرا", "قرايه", "قراءة", "قولي", "بصوت", "لوحدك")
        ) {
            val off = c.has("بلاش", "وقف", "متبقاش", "قفل", "اقفل", "بطلي")
            return Step(if (off) Kind.NOTIFY_ALOUD_OFF else Kind.NOTIFY_ALOUD_ON, original = clause)
        }

        // ---- his notifications ----
        if (c.has("اشعارات") || (c.has("جديد") && c.has("فيه", "في", "ايه"))) {
            val clear = c.has("اقفل", "امسح", "شيل", "مسح", "قفل", "امسحي")
            return Step(if (clear) Kind.CLEAR_NOTIFS else Kind.NOTIFS, original = clause)
        }

        // ---- something about himself that he wants remembered ----
        if (c.startsWith("خلي", "خليك", "فاكر", "افتكر") && c.n >= 3 &&
            !c.has(*TIMER_WORDS.toTypedArray()) && !c.has(*REMIND_WORDS.toTypedArray()) &&
            !c.has(*EXPENSE_WORDS.toTypedArray())
        ) {
            return Step(Kind.PREFERENCE, target = clause, original = clause)
        }

        // ---- a correction: «لأ مش كده»، «قصدي بكرة» ----
        if (c.startsVerb(*CORRECTION_WORDS.toTypedArray()) ||
            c.hasPhrase("مش كده", "مش كدا", "قصدي", "قصدت")
        ) {
            return Step(Kind.CORRECTION, target = c.restFrom(1), original = clause)
        }

        // ---- what time it is, and what he already spent ----
        if (c.hasPhrase(
                "كام ساعه", "ساعه كام", "وقت كام", "ايه التاريخ", "تاريخ النهارده", "كام التاريخ", "تاريخ اليوم"
            )
        ) {
            return Step(Kind.TIME_NOW, original = clause)
        }
        // «ايه مالي» / «فلوسي راحت فين»: the same total, without him having to say «صرفت».
        if (c.has("مالي", "فلوسي", "مصاريفي", "حسابي", "كفيتي")) {
            val whenPart = when {
                c.has("نهارده", "انهارده", "يوم") -> "اليوم"
                c.has("شهر") -> "الشهر"
                else -> "الكل"
            }
            return Step(Kind.MY_MONEY, target = whenPart, original = clause)
        }
        if (c.has(*SPEND_WORDS.toTypedArray()) && c.has("كام", "قد", "بكام")) {
            val whenPart = when {
                c.has("نهارده", "يوم") -> "اليوم"
                c.has("شهر") -> "الشهر"
                else -> "الكل"
            }
            return Step(Kind.SPEND, target = whenPart, original = clause)
        }
        if (c.has("مهامي", "مهام", "تاسكات", "مهمات") || c.hasPhrase("عندي ايه", "ورايا ايه")) {
            return Step(Kind.MY_TASKS, original = clause)
        }
        if (c.startsVerb(*DONE_WORDS.toTypedArray()) && c.n >= 2) {
            return Step(Kind.DONE_TASK, target = tidy(c.restFrom(1)), original = clause)
        }
        if (c.joined in REPEAT_WORDS) return Step(Kind.REPEAT, original = clause)

        // ---- the phone's own switches ----
        if (c.has(*LIGHT_WORDS.toTypedArray())) {
            val off = c.has("اقفل", "اطفي", "طفي", "اقفلي", "وقف")
            return Step(Kind.FLASHLIGHT, target = if (off) "off" else "on", original = clause)
        }
        if (c.has(*MUSIC_WORDS.toTypedArray())) {
            val what = when {
                c.has("وقف", "اقفل", "بطل", "اسكت") -> "pause"
                c.has("التالي", "بعدها", "غير") -> "next"
                c.has("قبله", "رجوع") -> "previous"
                else -> ""
            }
            if (what.isNotEmpty()) return Step(Kind.MUSIC, target = what, original = clause)
        }
        if ((c.has("صوت", "المايك") || c.hasPhrase("الصوت")) &&
            !c.has(*ASKING.toTypedArray()) && !c.hasVerb(*OPEN_VERBS.toTypedArray())
        ) {
            if (c.has(*SILENT.toTypedArray())) return Step(Kind.MUTE, original = clause)
            if (c.has(*SOFTER.toTypedArray())) return Step(Kind.VOLUME_DOWN, original = clause)
            if (c.has(*LOUDER.toTypedArray())) return Step(Kind.VOLUME_UP, original = clause)
        }

        // ---- money in, and money owed ----
        if (c.has(*INCOME_WORDS.toTypedArray()) &&
            (Regex("\\d").containsMatchIn(clause) || Numbers.toInt(clause) != null || c.has("مرتب", "راتب"))
        ) {
            return Step(Kind.INCOME, original = clause)
        }
        if (c.has(*DEBT_WORDS.toTypedArray()) && c.has("فلوس", "جنيه", "مبلغ", "عليا", "لي")) {
            return Step(Kind.DEBT, original = clause)
        }

        // ---- what is on the phone ----
        if (c.has("كام") && c.has("تطبيق", "تطبيقات", "برنامج")) return Step(Kind.APPS, original = clause)
        if (c.has("قايمه", "قائمه", "ليسته", "لسته") && c.has("تطبيقات", "تطبيق", "برامج")) {
            return Step(Kind.APPS, original = clause)
        }
        // «شاشات الإعدادات»: the screens inside an app, not a reading of this one.
        val screensAt = c.f.indexOfFirst { it in setOf("شاشات", "صفحات") }
        if (screensAt >= 0 && screensAt < c.n - 1 && c.f.drop(screensAt + 1).any { it !in FILLER }) {
            return Step(Kind.SCREENS, target = tidy(c.restFrom(screensAt + 1)), original = clause)
        }
        if (c.has("حاله", "اخبار") && c.has("فون", "تليفون", "جهاز")) {
            return Step(Kind.DEVICE, target = "كل", original = clause)
        }

        // ---- reading the screen ----
        if (c.has(*READ_WORDS.toTypedArray()) || (c.has("شاشه") && c.has("فيها", "ايه", "لي", "اللي")) ||
            (c.n <= 2 && c.has("شاشه"))
        ) {
            return Step(Kind.READ_SCREEN, original = clause)
        }
        val waitAt = c.f.indexOfFirst { it in WAIT_WORDS }
        if (waitAt >= 0) {
            var from = waitAt + 1
            while (from < c.n && c.f[from] in setOf("لحد", "لما", "حتى", "على", "ما", "ان")) from++
            val target = tidy(c.restFrom(from))
            if (target.isNotBlank()) return Step(Kind.WAIT_FOR, target = target, original = clause)
        }

        // ---- moving around the screen, before any name that looks like a place ----
        if (c.startsVerb(*BACK_WORDS.toTypedArray()) || (c.startsWith("روح", "ارجع") && c.has(*BACK_WORDS.toTypedArray()))) {
            return Step(Kind.BACK, original = clause)
        }
        if (c.has(*DOWN_WORDS.toTypedArray())) return Step(Kind.SCROLL_DOWN, original = clause)
        if (c.has(*UP_WORDS.toTypedArray())) return Step(Kind.SCROLL_UP, original = clause)

        // ---- typing and tapping ----
        if (c.startsVerb(*TYPE_VERBS.toTypedArray())) {
            var from = 1
            while (from < c.n && c.f[from] in setOf("لي", "لى")) from++
            val rest = c.restFrom(from)
            if (rest.isBlank()) return Step(Kind.TYPE, original = clause)
            // «اكتب في خانة البحث مرحبا»: the box is the part he names as a box.
            val words = rest.split(Regex("\\s+")).filter { it.isNotBlank() }
            val head = foldWord(words.firstOrNull().orEmpty())
            if (head in setOf("في", "ف", "جوه", "داخل") && words.size >= 3) {
                val after = words.drop(1)
                var lastField = -1
                for (i in after.indices) if (foldWord(after[i]) in FIELD_WORDS) lastField = i
                if (lastField >= 0 && lastField < after.size - 1) {
                    return Step(
                        Kind.TYPE,
                        target = after.take(lastField + 1).joinToString(" "),
                        extra = after.drop(lastField + 1).joinToString(" "),
                        original = clause
                    )
                }
                return Step(Kind.TYPE, extra = after.joinToString(" "), original = clause)
            }
            return Step(Kind.TYPE, extra = rest, original = clause)
        }
        if (c.startsVerb(*TAP_VERBS.toTypedArray())) {
            var from = 1
            while (from < c.n && c.f[from] in setOf("على", "علي", "ف", "في", "عليه")) from++
            return Step(Kind.TAP, target = tidy(c.restFrom(from)), original = clause)
        }

        // ---- the things he adds up ----
        if (c.has(*TIMER_WORDS.toTypedArray())) {
            // «فاضل كام على المؤقت» is a question, «وقف المؤقت» is the off switch.
            val left = c.has("فاضل", "باقي", "كام", "قد")
            val stop = c.has("وقف", "الغي", "امسح", "اقفل", "شيل", "الغيه", "بطلي")
            val again = c.has("كمل", "كمّل", "كملها", "كمّلها", "استمر", "رجع", "رجّع")
            if (left) return Step(Kind.TIMER_LEFT, original = clause)
            if (stop) return Step(Kind.TIMER_CANCEL, original = clause)
            if (again) return Step(Kind.TIMER_RESUME, original = clause)
            return Step(Kind.TIMER, original = clause)
        }
        if (c.has(*REMIND_WORDS.toTypedArray())) {
            // «نبهني بعد 10 دقايق» is a countdown, not a clock time.
            val countdown = c.has("بعد") &&
                (Numbers.toInt(clause) != null || Regex("\\d+").containsMatchIn(clause))
            return Step(if (countdown) Kind.TIMER else Kind.REMIND, original = clause)
        }
        if (c.has(*EXPENSE_WORDS.toTypedArray())) return Step(Kind.EXPENSE, original = clause)
        if (c.has(*TASK_WORDS.toTypedArray()) ||
            (c.startsWith(*TASK_STARTERS.toTypedArray()) && c.has("مهمه", "لازم", "تاسك"))
        ) {
            return Step(Kind.TASK, original = clause)
        }
        if (c.has(*CALL_WORDS.toTypedArray()) &&
            (Regex("\\d{4,}").containsMatchIn(clause) || c.n >= 2)
        ) {
            return Step(Kind.CALL, original = clause)
        }
        if (c.startsWith("انسخ", "كوبي", "copy")) return Step(Kind.COPY, original = clause)
        if (c.startsWith("الصق", "لصق", "بست", "paste")) return Step(Kind.PASTE, original = clause)

        // ---- opening something ----
        val openAt = c.b.indexOfFirst { it in OPEN_VERBS }
        if (openAt >= 0) {
            var from = openAt + 1
            while (from < c.n && c.f[from] in FILLER) from++
            // «افتح الإعدادات على الواي فاي»: two parts, the app and the screen inside it.
            val inside = c.f.drop(from).indexOfFirst {
                it == "على" || it == "علي" || it == "في" || it == "جوه" || it == "جوا" || it == "داخل"
            }
            if (inside > 0) {
                val words = c.restFrom(from).split(Regex("\\s+"))
                val app = tidy(words.take(inside).joinToString(" "))
                val screen = tidy(words.drop(inside + 1).joinToString(" "))
                if (app.isNotBlank() && screen.isNotBlank()) {
                    return Step(Kind.OPEN_SCREEN, target = app, extra = screen, original = clause)
                }
            }
            val name = tidy(c.restFrom(from))
            if (name.isBlank()) return Step(Kind.OPEN_APP, original = clause)
            // «هات الريبو أشوف» is a sentence, not an app name: if the name is long and the
            // phone does not have an app by that name, this is a question for the model, not a
            // wrong guess about which app to open.
            // «هات الريبو أشوف» مش اسم تطبيق: كلمة من كلام الكلام نفسه معناها إن الجملة سؤال،
            // والموديل يرد عليها أحسن من إن نبض يسأل «تقصد أنهي تطبيق؟».
            val tooLong = name.split(Regex("\\s+")).size >= 3
            val chatty = c.f.drop(from).any { it in CHAT_WORDS }
            if (!knows(name) && (tooLong || chatty)) {
                return Step(Kind.UNKNOWN, original = clause)
            }
            return Step(Kind.OPEN_APP, target = name, original = clause)
        }

        // ---- a message for someone, waiting for his yes ----
        val sending = c.has("ابعت", "ابعتها", "رساله", "قول", "قولها")
        if (sending && (c.has(*WHATSAPP_WORDS.toTypedArray()) || c.hasVerb("ابعت", "ابعتها"))) {
            val at = c.f.indexOfFirst { it == "ل" || it == "لـ" || (it.startsWith("ل") && it.length > 3) }
            if (at >= 0 && at < c.n - 1) {
                val joinedContact = c.f[at].length > 1 && c.f[at].startsWith("ل")
                val after = if (joinedContact) {
                    listOf(c.raw[at].trim().removePrefix("ل")) +
                        c.restFrom(at + 1).split(Regex("\\s+"))
                } else {
                    c.restFrom(at + 1).split(Regex("\\s+"))
                }
                val marker = after.indexOfFirst {
                    Egyptian.foldWord(it) in setOf("اني", "ان", "إن", "اني", "قولها", "يقول", "رساله", ":", "بأن")
                }
                val contact = if (marker > 0) after.take(marker).joinToString(" ") else after.first()
                // «إني جاي» keeps its «إني»: it is part of what he wants to say.
                val message = if (marker > 0) after.drop(marker).joinToString(" ")
                else after.drop(1).joinToString(" ")
                if (contact.isNotBlank()) {
                    return Step(Kind.SEND, target = tidy(contact), extra = message, original = clause)
                }
            }
        }
        if (c.joined in CONFIRM_WORDS) return Step(Kind.CONFIRM, original = clause)

        // ---- WhatsApp itself: «ابعت واتساب لـ…» ----
        if (c.has(*WHATSAPP_WORDS.toTypedArray()) && c.has(*SEND_WORDS.toTypedArray())) {
            return Step(Kind.WHATSAPP, original = clause)
        }

        // ---- a question about the phone, or the name of a screen ----
        val device = c.has(*DEVICE_WORDS.toTypedArray()) || c.hasPhrase("واي فاي")
        if (device) {
            val asking = c.has(*ASKING.toTypedArray())
            if (!asking && c.n <= 3 && SettingsScreens.find(clause) != null) {
                return Step(Kind.OPEN_SCREEN, target = "", extra = tidy(clause), original = clause)
            }
            val what = when {
                c.has("بطاريه", "شحن") -> "بطاريه"
                c.hasPhrase("واي فاي", "وايفاي") || c.has("شبكه", "نت", "النت", "انترنت") -> "شبكه"
                c.has("صوت", "مايك") -> "صوت"
                else -> "كل"
            }
            return Step(Kind.DEVICE, target = what, original = clause)
        }

        // ---- «الواي فاي» on its own: he named the screen, not the verb ----
        if (c.n <= 3 && SettingsScreens.find(clause) != null) {
            return Step(Kind.OPEN_SCREEN, target = "", extra = tidy(clause), original = clause)
        }

        // ---- «واتساب» on its own, when it really is an app on this phone ----
        if (c.n <= 3 && knows(clause)) return Step(Kind.OPEN_APP, target = tidy(clause), original = clause)

        return Step(Kind.UNKNOWN, original = clause)
    }

    /** «للإعدادات» و«للواتس»: the letter he leans on is not part of the name. */
    private fun tidy(name: String): String {
        val words = name.split(Regex("\\s+")).filter { it.isNotBlank() }.toMutableList()
        if (words.isEmpty()) return ""
        val first = words[0]
        if (first.length > 4 && first.startsWith("لل")) {
            words[0] = "ال" + first.substring(2)
        } else if (first.length > 3 && first.startsWith("ل")) {
            words[0] = first.substring(1)
        }
        return words.joinToString(" ")
    }

    // ---- a first guess at an unclear sentence ----------------------------

    /**
     * When it truly does not know, this is the one question worth asking: what it probably
     * missed, and the words that would have made it clear. Null when there is no honest guess.
     */
    fun guess(sentence: String): String? {
        val c = Clause(sentence)
        if (c.n == 0) return null
        if (c.hasVerb(*OPEN_VERBS.toTypedArray())) return "أفتح إيه بالظبط؟ قول «افتح» وبعدها اسم التطبيق."
        if (c.has(*TAP_VERBS.toTypedArray())) return "أدوس على إيه؟ قول «دوس على» وبعدها الكلمة اللي على الشاشة."
        if (c.has(*TYPE_VERBS.toTypedArray())) return "أكتب إيه؟ قول «اكتب» وبعدها الكلام."
        if (c.has(*TIMER_WORDS.toTypedArray())) return "المؤقت كام؟ قول «تايمر 5 دقايق»."
        if (c.has(*REMIND_WORDS.toTypedArray())) return "أفكّرك بإيه وامتى؟ قول «فكرني بكرة الساعة 9»."
        if (c.has(*EXPENSE_WORDS.toTypedArray())) return "دفعت كام؟ قول «دفعت 50 جنيه بنزين»."
        if (c.has(*CALL_WORDS.toTypedArray())) return "أكلّم مين؟ قول «اتصل بـ 01000000000»."
        return null
    }
}
