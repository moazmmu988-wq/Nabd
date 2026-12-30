package com.moaz.nabd

/**
 * The screens inside Settings, with the words he says for them, and the action Android publishes
 * for each one. Pure text on purpose: the folding can be tested without a phone, and the action
 * strings are checked against the real ones on the device (see AccessibilityTest).
 */
object SettingsScreens {

    data class Hit(val label: String, val action: String)

    const val WIFI = "android.settings.WIFI_SETTINGS"
    const val DATA = "android.settings.DATA_ROAMING_SETTINGS"
    const val BLUETOOTH = "android.settings.BLUETOOTH_SETTINGS"
    const val AIRPLANE = "android.settings.AIRPLANE_MODE_SETTINGS"
    const val DISPLAY = "android.settings.DISPLAY_SETTINGS"
    const val SOUND = "android.settings.SOUND_SETTINGS"
    const val BATTERY = "android.settings.BATTERY_SAVER_SETTINGS"
    const val STORAGE = "android.settings.INTERNAL_STORAGE_SETTINGS"
    const val APPS = "android.settings.APPLICATION_SETTINGS"
    const val LANGUAGE = "android.settings.LOCALE_SETTINGS"
    const val LOCATION = "android.settings.LOCATION_SOURCE_SETTINGS"
    const val SECURITY = "android.settings.SECURITY_SETTINGS"
    const val DATE = "android.settings.DATE_SETTINGS"
    const val ACCOUNTS = "android.settings.SYNC_SETTINGS"
    const val ABOUT = "android.settings.DEVICE_INFO_SETTINGS"

    /** Spoken words → the screen. Written the way he speaks, folded by [Apps.squash]. */
    private val TABLE = listOf(
        Triple("واي فاي", "Wi-Fi", WIFI),
        Triple("wi fi", "Wi-Fi", WIFI),
        Triple("الشبكه", "Wi-Fi", WIFI),
        Triple("النت", "البيانات", DATA),
        Triple("بيانات الموبايل", "البيانات", DATA),
        Triple("بلوتوث", "البلوتوث", BLUETOOTH),
        Triple("طيران", "الطيران", AIRPLANE),
        Triple("الشاشه", "الشاشة", DISPLAY),
        Triple("سطوع", "الشاشة", DISPLAY),
        Triple("الصوت", "الصوت", SOUND),
        Triple("النغمه", "الصوت", SOUND),
        Triple("البطاريه", "البطارية", BATTERY),
        Triple("التخزين", "التخزين", STORAGE),
        Triple("المساحه", "التخزين", STORAGE),
        Triple("التطبيقات", "التطبيقات", APPS),
        Triple("اللغه", "اللغة", LANGUAGE),
        Triple("الموقع", "الموقع", LOCATION),
        Triple("الامان", "الأمان", SECURITY),
        Triple("الوقت", "الوقت", DATE),
        Triple("التاريخ", "الوقت", DATE),
        Triple("الحسابات", "الحسابات", ACCOUNTS),
        Triple("عن التليفون", "عن التليفون", ABOUT)
    )

    /** The Settings screen he named, if he named one. */
    fun find(spoken: String): Hit? {
        val want = Apps.squash(spoken)
        if (want.isEmpty()) return null
        val exact = TABLE.firstOrNull { Apps.squash(it.first) == want }
        if (exact != null) return Hit(exact.second, exact.third)
        val inside = TABLE.firstOrNull {
            val k = Apps.squash(it.first)
            k.length >= 3 && (want.contains(k) || k.contains(want))
        }
        return inside?.let { Hit(it.second, it.third) }
    }
}
