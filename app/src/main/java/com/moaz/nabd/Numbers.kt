package com.moaz.nabd

/**
 * Numbers the way he says them: «مية وخمسين» is 150, «تلتمية» is 300, «خمسة وسبعين» is 75.
 * The recogniser rarely writes digits, so the words have to add up.
 */
object Numbers {

    private val WORDS = mapOf(
        "صفر" to 0, "واحد" to 1, "واحدة" to 1, "اتنين" to 2, "اثنين" to 2, "تونة" to 2,
        "تلاتة" to 3, "تلات" to 3, "ثلاثة" to 3, "اربعة" to 4, "أربعة" to 4, "خمسة" to 5,
        "ستة" to 6, "سبعة" to 7, "تمانية" to 8, "ثمانية" to 8, "تسعة" to 9, "عشرة" to 10, "عشر" to 10, "عشره" to 10,
        "حداشر" to 11, "احداشر" to 11, "اتناشر" to 12, "تلاتاشر" to 13, "اربعتاشر" to 14,
        "خمستاشر" to 15, "ستاشر" to 16, "سبعتاشر" to 17, "تمنتاشر" to 18, "تسعتاشر" to 19,
        "عشرين" to 20, "تلاتين" to 30, "ثلاثين" to 30, "اربعين" to 40, "خمسين" to 50,
        "ستين" to 60, "سبعين" to 70, "تمانين" to 80, "تسعين" to 90,
        "مية" to 100, "ميه" to 100, "ميتين" to 200, "تلتمية" to 300, "تلتميه" to 300,
        "ربعمية" to 400, "خمسمية" to 500, "خمسميه" to 500, "ستمية" to 600, "سبعمية" to 700,
        "تمنمية" to 800, "تسعمية" to 900, "ألف" to 1000, "الف" to 1000, "ألفين" to 2000
    )

    /** «ألف» multiplies what came before it: «مية وخمسين ألف» is 150,000, not 1,150. */
    private val THOUSAND = setOf("الف", "ألف", "الاف", "آلاف")
    private val MILLION = setOf("مليون", "مليونين", "المليون")

    /** Adds up the words in the sentence: hundreds + tens + units, or null when there is none. */
    fun toInt(text: String): Int? {
        val tokens = text.split(Regex("[\\s،,.]+"))
        var total = 0
        var seen = false
        for (raw in tokens) {
            // «مية وخمسين» arrives as one word with the و stuck to it.
            val t = raw.removePrefix("و").trim()
            if (t in THOUSAND) {
                seen = true
                total = if (total == 0) 1000 else total * 1000
                continue
            }
            if (t in MILLION) {
                seen = true
                total = if (total == 0) 1_000_000 else total * 1_000_000
                continue
            }
            val n = WORDS[t] ?: continue
            seen = true
            total += n
        }
        return if (seen) total else null
    }

}
