package com.moaz.nabd

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager

/**
 * Every app on the phone, and the name he says turned into the right one of them.
 *
 * The old code compared what he said with the app's own label, which is English on his phone
 * («واتساب» never matches "WhatsApp"), and it only looked at packages the launcher exposes.
 * Here the list is built once from the launcher's own query, and a spoken name is matched
 * against the Arabic names he actually uses, the label, and the package name.
 */
object Apps {

    data class App(val label: String, val pkg: String)

    @Volatile private var cached: List<App>? = null


    /** What the phone will actually launch: the launcher's own list, not a guess. */
    fun all(ctx: Context): List<App> {
        cached?.let { return it }
        val pm = ctx.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = runCatching {
            pm.queryIntentActivities(intent, PackageManager.MATCH_ALL)
        }.getOrDefault(emptyList())
        val out = LinkedHashMap<String, App>()
        for (ri in resolved) {
            val pkg = ri.activityInfo?.packageName ?: continue
            val label = runCatching { ri.loadLabel(pm).toString() }.getOrDefault(pkg)
            out.putIfAbsent(pkg, App(label, pkg))
        }
        // Anything with a launch intent that the query missed (some launchers hide entries).
        for (ai in runCatching { pm.getInstalledApplications(PackageManager.GET_META_DATA) }.getOrDefault(emptyList())) {
            if (out.containsKey(ai.packageName)) continue
            if (pm.getLaunchIntentForPackage(ai.packageName) == null) continue
            val label = runCatching { pm.getApplicationLabel(ai).toString() }.getOrDefault(ai.packageName)
            out[ai.packageName] = App(label, ai.packageName)
        }
        val list = out.values.sortedBy { it.label.lowercase() }
        cached = list
        return list
    }

    fun forget() { cached = null }

    /** The Arabic names he uses, mapped to packages. */
    private val ALIASES = mapOf(
        "واتساب" to "com.whatsapp", "واتس" to "com.whatsapp", "whatsapp" to "com.whatsapp",
        "يوتيوب" to "com.google.android.youtube", "youtube" to "com.google.android.youtube",
        "انستجرام" to "com.instagram.android", "انستا" to "com.instagram.android",
        "instagram" to "com.instagram.android",
        "فيسبوك" to "com.facebook.katana", "فيس" to "com.facebook.katana",
        "facebook" to "com.facebook.katana",
        "تليجرام" to "org.telegram.messenger", "تلجرام" to "org.telegram.messenger",
        "telegram" to "org.telegram.messenger",
        "كروم" to "com.android.chrome", "المتصفح" to "com.android.chrome", "chrome" to "com.android.chrome",
        "الاعدادات" to "com.android.settings", "اعدادات" to "com.android.settings",
        "settings" to "com.android.settings", "ضبط" to "com.android.settings",
        "الكاميرا" to "com.sec.android.app.camera", "كاميرا" to "com.sec.android.app.camera",
        "الاله الحاسبه" to "com.sec.android.app.popupcalculator",
        "الحاسبه" to "com.sec.android.app.popupcalculator",
        "المعرض" to "com.sec.android.gallery3d", "الصور" to "com.sec.android.gallery3d",
        "gallery" to "com.sec.android.gallery3d",
        "الموسيقى" to "com.sec.android.app.music", "الاغاني" to "com.sec.android.app.music",
        "الساعه" to "com.sec.android.app.clockpackage", "المنبه" to "com.sec.android.app.clockpackage",
        "جوجل" to "com.google.android.googlequicksearchbox", "google" to "com.google.android.googlequicksearchbox",
        "بلاي ستور" to "com.android.vending", "المتجر" to "com.android.vending",
        "المتجر بلاي" to "com.android.vending", "play store" to "com.android.vending",
        "جيميل" to "com.google.android.gm", "الايميل" to "com.google.android.gm", "gmail" to "com.google.android.gm",
        "الخريطه" to "com.google.android.apps.maps", "الخرايط" to "com.google.android.apps.maps",
        "maps" to "com.google.android.apps.maps",
        "تيك توك" to "com.zhiliaoapp.musically", "tiktok" to "com.zhiliaoapp.musically",
        "تويتر" to "com.twitter.android", "اكس" to "com.twitter.android", "x" to "com.twitter.android",
        "تليفون" to "com.samsung.android.dialer", "التليفون" to "com.samsung.android.dialer",
        "الاتصالات" to "com.samsung.android.dialer", "الديالر" to "com.samsung.android.dialer",
        "الرسايل" to "com.samsung.android.messaging", "الرسائل" to "com.samsung.android.messaging",
        "التقويم" to "com.samsung.android.calendar", "الكالندر" to "com.samsung.android.calendar",
        "الملاحظات" to "com.samsung.android.app.notes", "نوتس" to "com.samsung.android.app.notes",
        "الالعاب" to "com.sec.android.app.gamehub",
        "سناب" to "com.snapchat.android", "سناب شات" to "com.snapchat.android",
        "snapchat" to "com.snapchat.android",
        "ماسنجر" to "com.facebook.orca", "messenger" to "com.facebook.orca",
        "درايف" to "com.google.android.apps.docs", "drive" to "com.google.android.apps.docs",
        "فوتو" to "com.google.android.apps.photos", "photos" to "com.google.android.apps.photos",
        "سبوتيفاي" to "com.spotify.music", "spotify" to "com.spotify.music",
        "نتفليكس" to "com.netflix.mediaclient", "netflix" to "com.netflix.mediaclient",
        "زوم" to "us.zoom.videomeetings", "zoom" to "us.zoom.videomeetings",
        "تيمز" to "com.microsoft.teams", "teams" to "com.microsoft.teams",
        "ديسكورد" to "com.discord", "discord" to "com.discord"
    )

    /**
     * The same app under the packages other phones ship it with. A Samsung has a camera, a
     * Google phone has one too, and he names it in Arabic either way. Tried after the first
     * table, so the phone's own build wins and this is only the second chance - never a second
     * key in the map above, which would silently replace the first.
     */
    private val MORE = listOf(
        "الكاميرا" to "com.google.android.GoogleCamera",
        "الكاميره" to "com.google.android.GoogleCamera",
        "الكاميرا" to "com.android.camera2",
        "التليفون" to "com.google.android.dialer",
        "الهاتف" to "com.google.android.dialer",
        "الرسايل" to "com.google.android.apps.messaging",
        "الرسائل" to "com.google.android.apps.messaging",
        "الحاسبه" to "com.google.android.calculator",
        "الاله الحاسبه" to "com.google.android.calculator",
        "الساعه" to "com.google.android.deskclock",
        "المنبه" to "com.google.android.deskclock",
        "التقويم" to "com.google.android.calendar",
        "الملاحظات" to "com.google.android.keep",
        "الكونتكتس" to "com.google.android.contacts",
        "جهات الاتصال" to "com.google.android.contacts",
        "الملفات" to "com.google.android.documentsui",
        "مدير الملفات" to "com.google.android.documentsui",
        "الاعدادات" to "com.google.android.settings"
    )

    /** Words that carry no name: the command itself and the filler he speaks. */
    private val FILLER = setOf(
        "يا", "لي", "لى", "و", "تطبيق", "برنامج", "ابل", "app",
        "افتح", "شغل", "ادخل", "دخل", "شغلي"
    )

    /** Egyptian speech, folded down to something comparable. */
    fun norm(s: String): String {
        val cleaned = s
            .replace(Regex("[\\u064B-\\u065F\\u0670\\u0640]"), "")
            .replace(Regex("[إأآٱ]"), "ا")
            .replace(Regex("ى"), "ي")
            .replace(Regex("ة"), "ه")
        val tokens = cleaned.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotBlank() }
        val kept = tokens.filter { it.lowercase() !in FILLER }
        return kept.joinToString(" ").lowercase()
    }

    fun squash(s: String): String {
        val n = norm(s).replace(" ", "")
        // «الكاميرا» and «كاميرا» are the same app to him.
        return if (n.length > 4 && n.startsWith("ال")) n.substring(2) else n
    }

    /** A package that is really installed and launchable, with its own label. */
    private fun launchable(ctx: Context, pkg: String): App? {
        if (pkg.isBlank()) return null
        ctx.packageManager.getLaunchIntentForPackage(pkg) ?: return null
        val label = runCatching {
            ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)
        return App(label, pkg)
    }

    /**
     * The app he meant, or null. The names he has already used for an app on this phone are
     * checked first, so the same word always lands on the same app and costs nothing to find.
     */
    fun find(ctx: Context, spoken: String): App? {
        if (squash(spoken).isEmpty()) return null
        Aliases.find(ctx, spoken)?.let { pkg ->
            val app = launchable(ctx, pkg)
            if (app != null) return app
            // Uninstalled since: forget the name rather than keep pointing at nothing.
            Aliases.forget(ctx, spoken)
        }
        val hit = match(ctx, spoken) ?: return null
        Aliases.remember(ctx, spoken, hit.pkg)
        return hit
    }

    /** The search itself, from the aliases down to the fuzzy last resort. */
    private fun match(ctx: Context, spoken: String): App? {
        val want = squash(spoken)
        if (want.isEmpty()) return null

        // First the packages the aliases name, checked directly: this works even when the system
        // hides the app list from us, which is what "opens nothing" looked like on his phone.
        fun direct(pkg: String): App? = launchable(ctx, pkg)
        ALIASES[want]?.let { direct(it) }?.let { return it }
        ALIASES.entries.firstOrNull { squash(it.key) == want }?.let { e -> direct(e.value)?.let { return it } }
        for ((k, pkg) in MORE) if (squash(k) == want) direct(pkg)?.let { return it }

        val list = all(ctx)
        ALIASES[want]?.let { pkg -> list.firstOrNull { it.pkg == pkg }?.let { return it } }
        ALIASES.entries.firstOrNull { squash(it.key) == want }?.let { e ->
            list.firstOrNull { it.pkg == e.value }?.let { return it }
        }
        for ((k, pkg) in MORE) if (squash(k) == want) list.firstOrNull { it.pkg == pkg }?.let { return it }
        // The package name itself, which is how he says the English ones.
        list.firstOrNull { it.pkg.equals(spoken.trim(), true) }?.let { return it }
        // Exact label, then a label that starts with what he said, then one that contains it.
        list.firstOrNull { squash(it.label) == want }?.let { return it }
        list.firstOrNull { squash(it.label).startsWith(want) }?.let { return it }
        list.firstOrNull { squash(it.label).contains(want) }?.let { return it }
        list.firstOrNull { it.pkg.lowercase().contains(want) }?.let { return it }
        // Last resort: the app's own name in Arabic, if the label is the English one.
        ALIASES.entries.firstOrNull { want.contains(squash(it.key)) }?.let { e ->
            list.firstOrNull { it.pkg == e.value }?.let { return it }
        }
        return null
    }

    fun open(ctx: Context, app: App): Boolean {
        val i = ctx.packageManager.getLaunchIntentForPackage(app.pkg) ?: return false
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        return runCatching { ctx.startActivity(i) }.isSuccess
    }

    /** The apps he opens most, as labels, for the home screen. Empty until there is a count. */
    fun mostUsed(ctx: Context, limit: Int = 5): List<String> = mostUsedApps(ctx, limit).map { it.label }

    /** The same list with their packages, for anything that needs to open them. */
    fun mostUsedApps(ctx: Context, limit: Int = 5): List<App> {
        if (limit <= 0) return emptyList()
        val ranked = runCatching { AppUse.ranked(ctx) }.getOrDefault(emptyList())
        if (ranked.isEmpty()) return emptyList()
        val installed = all(ctx).associateBy { it.pkg }
        val out = ArrayList<App>()
        for ((pkg, _) in ranked) {
            val app = installed[pkg] ?: launchable(ctx, pkg) ?: continue
            out.add(app)
            if (out.size >= limit) break
        }
        return out
    }

    /** Only what he can launch, for the list he asked to see. */
    fun names(ctx: Context): List<String> = all(ctx).map { it.label }
}
