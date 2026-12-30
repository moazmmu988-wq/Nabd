package com.moaz.nabd

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale

object Notify {
    const val CHANNEL = "nabd"

    fun ensure(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "نَبْض", NotificationManager.IMPORTANCE_HIGH).apply {
                    description = "تذكيرات ومؤقتات نَبْض"
                }
            )
        }
    }

    fun build(ctx: Context, title: String, text: String, ongoing: Boolean = false): Notification {
        ensure(ctx)
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val b = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            Notification.Builder(ctx, CHANNEL) else @Suppress("DEPRECATION") Notification.Builder(ctx)
        return b.setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(ongoing)
            .build()
    }
}

/** Exact reminders, the only way a reminder actually fires on time. */
object Reminders {
    fun schedule(ctx: Context, id: Long, title: String, at: Long) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(
            ctx, id.toInt(), Intent(ctx, ReminderReceiver::class.java).putExtra("title", title),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !am.canScheduleExactAlarms()) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        } else {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        }
    }

    fun cancel(ctx: Context, id: Long) {
        val am = ctx.getSystemService(AlarmManager::class.java) ?: return
        val pi = PendingIntent.getBroadcast(
            ctx, id.toInt(), Intent(ctx, ReminderReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        am.cancel(pi)
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val title = intent.getStringExtra("title") ?: "تذكير من نَبْض"
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm?.notify(title.hashCode(), Notify.build(ctx, "نَبْض", title))
    }
}

/** The countdown: persisted so it survives a restart, an exact alarm at the end, a live notification. */
class TimerController(private val ctx: Context, private val store: Store) {
    var total by mutableStateOf(0)
        private set
    var remaining by mutableStateOf(0)
        private set
    var paused by mutableStateOf(false)
        private set
    var label by mutableStateOf("مؤقت نَبْض")
        private set
    var running by mutableStateOf(false)
        private set

    private var endAt = 0L

    init {
        val saved = store.loadTimer()
        if (saved != null) {
            total = saved.optInt("total")
            label = saved.optString("label", "مؤقت نَبْض")
            paused = saved.optBoolean("paused")
            remaining = saved.optInt("remaining")
            endAt = saved.optLong("endAt")
            running = if (paused) true else endAt > System.currentTimeMillis()
            if (!paused && endAt > 0) remaining = ((endAt - System.currentTimeMillis()) / 1000).toInt().coerceAtLeast(0)
        }
    }

    fun start(secs: Int, name: String) {
        total = secs
        remaining = secs
        label = name
        paused = false
        running = true
        endAt = System.currentTimeMillis() + secs * 1000L
        persist()
        runCatching { TimerService.start(ctx) }
    }

    fun tick() {
        if (!running || paused) return
        remaining = ((endAt - System.currentTimeMillis()) / 1000).toInt().coerceAtLeast(0)
        if (remaining == 0) {
            running = false
            store.saveTimer(null)
            runCatching { TimerService.stop(ctx) }
            val nm = ctx.getSystemService(NotificationManager::class.java)
            nm?.notify(77, Notify.build(ctx, "نَبْض", "$label خلص"))
        }
    }

    fun togglePause() {
        if (!running) return
        paused = !paused
        if (paused) {
            remaining = ((endAt - System.currentTimeMillis()) / 1000).toInt().coerceAtLeast(0)
        } else {
            endAt = System.currentTimeMillis() + remaining * 1000L
        }
        persist()
        runCatching { TimerService.start(ctx) }
    }

    fun cancel() {
        running = false
        paused = false
        remaining = 0
        store.saveTimer(null)
        runCatching { TimerService.stop(ctx) }
    }

    private fun persist() {
        store.saveTimer(
            JSONObject()
                .put("total", total).put("remaining", remaining).put("paused", paused)
                .put("label", label).put("endAt", endAt).toString()
        )
    }
}

/** One parsed command and what happened. */
data class CommandResult(
    val ok: Boolean,
    val title: String,
    val detail: String,
    val color: Color,
    val undo: (() -> Unit)? = null
)

/**
 * The Egyptian command layer: the same shapes the preview understands, backed by the database,
 * AlarmManager, the timer service and real intents. Anything it cannot place goes to Gemini.
 */
class NabdBrain(
    private val ctx: Context,
    private val store: Store,
    private val timer: TimerController
) {

    private fun digits(s: String): String = s
        .replace('٠', '0').replace('١', '1').replace('٢', '2').replace('٣', '3').replace('٤', '4')
        .replace('٥', '5').replace('٦', '6').replace('٧', '7').replace('٨', '8').replace('٩', '9')

    private fun wordsNumber(s: String): Int? = when {
        s.contains("نص ساعة") -> 30
        s.contains("ميتين") -> 200
        s.contains("مية") -> 100
        s.contains("خمسمية") -> 500
        s.contains("ألف") || s.contains("الف") -> 1000
        else -> null
    }

    fun run(raw: String): CommandResult {
        val text = digits(raw.trim())
        if (text.isEmpty()) return CommandResult(false, "لم أفهم الأمر بدقة", "اكتب أو قول أمرك تاني", Danger)

        // Timer
        if (Regex("تايمر|مؤقت|عاير|عدّاد|عداد").containsMatchIn(text)) {
            val secs = parseDuration(text)
            val name = if (text.contains("شاي")) "مؤقت الشاي" else "مؤقت نَبْض"
            timer.start(secs, name)
            val mins = if (secs % 60 == 0) "${secs / 60} دقائق" else "$secs ثانية"
            return CommandResult(true, "تم التنفيذ • تايمر", "تم تشغيل مؤقت لمدة $mins", GoldLight)
        }

        // Reminder
        if (Regex("فكرني|ذكرني|فكّرني|معاد|ميعاد|تذكير").containsMatchIn(text)) {
            val at = parseWhen(text)
            val title = cleanReminderTitle(text)
            val id = store.addRem(title, labelFor(at), at)
            Reminders.schedule(ctx, id, title, at)
            return CommandResult(true, "تم التنفيذ • تذكير", "تذكير: $title — ${labelFor(at)}", Amber) {
                store.delete("rem", id)
                Reminders.cancel(ctx, id)
            }
        }

        // Expense
        if (Regex("دفعت|صرفت|اشتريت|حسبت").containsMatchIn(text)) {
            val amount = parseAmount(text)
            val cat = category(text)
            val note = text.replace(Regex("دفعت|صرفت|اشتريت|جنيه|ج\\.م|بـ|على|في|\\d+"), " ")
                .replace(Regex("\\s+"), " ").trim().ifEmpty { cat }
            val id = store.addTx(amount, note, cat)
            return CommandResult(true, "تم التنفيذ • مصروف", "مصروف $amount ج.م — $cat", Danger) {
                store.delete("tx", id)
            }
        }

        // Task
        if (Regex("مهمة|لازم|ضيف").containsMatchIn(text)) {
            val title = text.replace(Regex("ضيف مهمة|ضيف|مهمة|عاجل|ضروري|لازم"), " ")
                .replace(Regex("\\s+"), " ").trim().ifEmpty { text }
            val high = Regex("عاجل|ضروري").containsMatchIn(text)
            val id = store.addTask(title, high)
            return CommandResult(true, "تم التنفيذ • مهمة", "مهمة: $title", Gold) {
                store.delete("task", id)
            }
        }

        // Open an app
        if (Regex("افتح|شغّل|شغل").containsMatchIn(text)) {
            val app = text.replace(Regex("افتح|شغّل|شغل|تطبيق|برنامج"), " ").trim()
            if (openApp(app)) return CommandResult(true, "تم التنفيذ • تطبيق", "فتحت $app", Success)
            return CommandResult(false, "لم أفهم الأمر بدقة", "مش لاقي تطبيق اسمه $app", Danger)
        }

        // Call
        val phone = Regex("(\\+?\\d[\\d ]{6,})").find(text)?.groupValues?.get(1)?.replace(" ", "")
        if (phone != null && Regex("اتصل|كلم|رن").containsMatchIn(text)) {
            call(phone)
            return CommandResult(true, "تم التنفيذ • اتصال", "فاتح الاتصال بـ $phone", Success)
        }

        // WhatsApp
        if (text.contains("واتساب") || text.contains("واتس")) {
            val target = phone
            val ok = openWhatsApp(target)
            return if (ok) CommandResult(true, "تم التنفيذ • واتساب", "فتحت واتساب", Success)
            else CommandResult(false, "لم أفهم الأمر بدقة", "واتساب مش متثبت على الجهاز", Danger)
        }

        return CommandResult(false, "لم أفهم الأمر بدقة", "جرّب: دفعت 150 جنيه قهوة، أو فكرني بكرة الساعة 9", Danger)
    }

    // ---- parsing ---------------------------------------------------------

    private fun parseDuration(text: String): Int {
        Regex("(\\d+)\\s*(دقيقة|دقايق|دقائق|د)").find(text)?.let { return it.groupValues[1].toInt() * 60 }
        Regex("(\\d+)\\s*(ثانية|ثواني|ث)").find(text)?.let { return it.groupValues[1].toInt() }
        Regex("(\\d+)\\s*(ساعة|ساعات|س)").find(text)?.let { return it.groupValues[1].toInt() * 3600 }
        wordsNumber(text)?.let { if (text.contains("نص ساعة")) return it * 60 }
        Regex("(\\d+)").find(text)?.let { return it.groupValues[1].toInt() * 60 }
        return 180
    }

    private fun parseAmount(text: String): Int {
        wordsNumber(text)?.let { return it }
        Regex("(\\d+)").find(text)?.let { return it.groupValues[1].toInt() }
        return 100
    }

    private fun category(text: String): String = when {
        Regex("بنزين|تاكسي|أوبر|مترو|مواصلات|عربية").containsMatchIn(text) -> "مواصلات"
        Regex("قهوة|أكل|اكل|فطار|غدا|عشا|مطعم|طعام").containsMatchIn(text) -> "طعام ومشروبات"
        Regex("فاتورة|كهربا|نت|إنترنت|انترنت|غاز").containsMatchIn(text) -> "فواتير"
        Regex("دوا|صيدلية|دكتور|فيتامين").containsMatchIn(text) -> "صحة"
        else -> "عام"
    }

    private fun parseWhen(text: String): Long {
        val cal = Calendar.getInstance()
        val now = System.currentTimeMillis()
        var dayOffset = 0
        if (text.contains("بعد بكرة")) dayOffset = 2 else if (text.contains("بكرة")) dayOffset = 1
        var hour = 9
        var minute = 0
        Regex("الساعة\\s*(\\d{1,2})(?::(\\d{1,2}))?").find(text)?.let {
            hour = it.groupValues[1].toInt()
            if (it.groupValues[2].isNotEmpty()) minute = it.groupValues[2].toInt()
        } ?: Regex("(\\d{1,2}):(\\d{2})").find(text)?.let {
            hour = it.groupValues[1].toInt()
            minute = it.groupValues[2].toInt()
        }
        if (Regex("بالليل|مساء|م$|العصر|المغرب").containsMatchIn(text) && hour < 12) hour += 12
        if (Regex("الصبح|صباح|الفجر").containsMatchIn(text) && hour == 12) hour = 0
        cal.timeInMillis = now
        cal.set(Calendar.HOUR_OF_DAY, hour)
        cal.set(Calendar.MINUTE, minute)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        cal.add(Calendar.DAY_OF_YEAR, dayOffset)
        if (dayOffset == 0 && cal.timeInMillis <= now) cal.add(Calendar.DAY_OF_YEAR, 1)
        return cal.timeInMillis
    }

    private fun labelFor(at: Long): String {
        val cal = Calendar.getInstance().apply { timeInMillis = at }
        val h = cal.get(Calendar.HOUR_OF_DAY)
        val m = cal.get(Calendar.MINUTE)
        val suffix = if (h < 12) "ص" else "م"
        val h12 = if (h % 12 == 0) 12 else h % 12
        val day = when {
            isSameDay(at, System.currentTimeMillis()) -> "اليوم"
            isSameDay(at, System.currentTimeMillis() + 86_400_000L) -> "بكرة"
            else -> String.format(Locale.US, "%d/%d", cal.get(Calendar.DAY_OF_MONTH), cal.get(Calendar.MONTH) + 1)
        }
        return String.format(Locale.US, "%s الساعة %d:%02d %s", day, h12, m, suffix)
    }

    private fun isSameDay(a: Long, b: Long): Boolean {
        val ca = Calendar.getInstance().apply { timeInMillis = a }
        val cb = Calendar.getInstance().apply { timeInMillis = b }
        return ca.get(Calendar.YEAR) == cb.get(Calendar.YEAR) &&
            ca.get(Calendar.DAY_OF_YEAR) == cb.get(Calendar.DAY_OF_YEAR)
    }

    private fun cleanReminderTitle(text: String): String {
        val t = text
            .replace(Regex("فكرني|ذكرني|فكّرني|تذكير"), " ")
            .replace(Regex("بكرة|بعد بكرة|النهاردة|اليوم"), " ")
            .replace(Regex("الساعة\\s*\\d{1,2}(:\\d{2})?"), " ")
            .replace(Regex("الصبح|بالليل|مساء|العصر"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return t.ifEmpty { "تذكير جديد" }
    }

    // ---- device actions --------------------------------------------------

    private fun openApp(name: String): Boolean {
        val n = name.trim()
        if (n.isEmpty()) return false
        val known = mapOf(
            "واتساب" to "com.whatsapp", "يوتيوب" to "com.google.android.youtube",
            "انستجرام" to "com.instagram.android", "فيسبوك" to "com.facebook.katana",
            "تليجرام" to "org.telegram.messenger", "كروم" to "com.android.chrome",
            "كاميرا" to "com.android.camera", "الاعدادات" to "com.android.settings",
            "الإعدادات" to "com.android.settings", "الالة الحاسبة" to "com.android.calculator2"
        )
        known[n]?.let { pkg ->
            val i = ctx.packageManager.getLaunchIntentForPackage(pkg)
            if (i != null) {
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { ctx.startActivity(i) }
                return true
            }
        }
        val pm = ctx.packageManager
        val apps = pm.getInstalledApplications(0)
        val hit = apps.firstOrNull { pm.getApplicationLabel(it).toString().contains(n) }
        if (hit != null) {
            pm.getLaunchIntentForPackage(hit.packageName)?.let {
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                runCatching { ctx.startActivity(it) }
                return true
            }
        }
        return false
    }

    private fun call(number: String) {
        val i = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { ctx.startActivity(i) }
    }

    private fun openWhatsApp(number: String?): Boolean {
        val url = if (number != null) "https://wa.me/$number" else "https://wa.me/"
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { ctx.startActivity(i) }.isSuccess
    }
}
