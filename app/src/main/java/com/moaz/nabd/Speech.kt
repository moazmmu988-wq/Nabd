package com.moaz.nabd

/**
 * What نَبْض says out loud. Digits read badly in Arabic speech («150» comes out as a string of
 * digits in some engines), so a number in a reply is turned into the words he would say:
 * 150 becomes «مية وخمسين».
 */
object Speech {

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
}
