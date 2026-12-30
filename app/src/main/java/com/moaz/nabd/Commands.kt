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
import com.moaz.nabd.Egyptian.Kind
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
    val undo: (() -> Unit)? = null,
    /** Set when it does not know what to do: the caller asks him and learns from his tap. */
    val learn: String? = null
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

    private companion object {
        /** How long the screen gets to settle between two steps of one sentence. */
        const val SETTLE_MS = 700L
    }

    private fun digits(s: String): String = s
        .replace('٠', '0').replace('١', '1').replace('٢', '2').replace('٣', '3').replace('٤', '4')
        .replace('٥', '5').replace('٦', '6').replace('٧', '7').replace('٨', '8').replace('٩', '9')

    /**
     * Numbers the way he says them: «مية وخمسين» is 150, «تلتمية» is 300, «خمسة وسبعين» is 75.
     * The recogniser rarely writes digits, so the words have to add up.
     */
    private fun wordsNumber(s: String): Int? = when {
        s.contains("نص ساعة") -> 30
        else -> Numbers.toInt(s)
    }

    /**
     * Nothing in a command may take the app down with it: an unexpected failure becomes an
     * answer, because the floating orb lives in this same process and would vanish with it.
     */
    fun run(raw: String): CommandResult {
        val result = try {
            route(raw)
        } catch (t: Throwable) {
            NabdLog.record(ctx, "خطأ", raw + " → " + (t.message ?: t.javaClass.simpleName))
            CommandResult(
                false, "حصلت مشكلة",
                "حصل خطأ وأنا بنفّذ الأمر، جرّب تاني أو بصيغة تانية.",
                Danger
            )
        }
        NabdLog.record(ctx, if (result.ok) "تم" else "مرفوض", raw + " → " + result.detail)
        return result
    }

    private fun dispatchOne(raw: String): CommandResult {
        val text = digits(raw.trim())
        if (text.isEmpty()) return CommandResult(false, "لم أفهم الأمر بدقة", "اكتب أو قول أمرك تاني", Danger)

        // Timer
        // Whole words only: «الإعدادات» contains «عداد», and that turned «افتح الإعدادات» into a
        // timer question instead of opening Settings.
        if (Regex("(?<![\\p{L}])(تايمر|مؤقت|عاير|عدّاد|عداد)(?![\\p{L}])").containsMatchIn(text)) {
            val secs = parseDuration(text)
                ?: return CommandResult(false, "تقصد إيه؟", "المؤقت كام دقيقة؟ قول مثلاً: تايمر 3 دقايق للشاي.", Amber)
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
            return CommandResult(true, "تم التنفيذ • تذكير", "تذكير: $title — ${labelFor(at)}", Amber, undo = {
                store.delete("rem", id)
                Reminders.cancel(ctx, id)
            })
        }

        // Expense
        if (Regex("دفعت|صرفت|اشتريت|حسبت").containsMatchIn(text)) {
            val amount = parseAmount(text)
                ?: return CommandResult(false, "تقصد إيه؟", "دفعت كام؟ قول مثلاً: دفعت 50 جنيه بنزين.", Amber)
            val cat = category(text)
            val note = text.replace(Regex("دفعت|صرفت|اشتريت|جنيه|ج\\.م|بـ|على|في|\\d+"), " ")
                .replace(Regex("\\s+"), " ").trim().ifEmpty { cat }
            val id = store.addTx(amount, note, cat)
            return CommandResult(true, "تم التنفيذ • مصروف", "مصروف $amount ج.م — $cat", Danger, undo = {
                store.delete("tx", id)
            })
        }

        // Task
        if (Regex("مهمة|لازم|ضيف").containsMatchIn(text)) {
            val title = text.replace(Regex("ضيف مهمة|ضيف|مهمة|عاجل|ضروري|لازم"), " ")
                .replace(Regex("\\s+"), " ").trim().ifEmpty { text }
            val high = Regex("عاجل|ضروري").containsMatchIn(text)
            val id = store.addTask(title, high)
            return CommandResult(true, "تم التنفيذ • مهمة", "مهمة: $title", Gold, undo = {
                store.delete("task", id)
            })
        }

        // Which apps are on the phone
        if (Regex("كام تطبيق|التطبيقات اللي|قايمة التطبيقات|عندي كام تطبيق").containsMatchIn(text)) {
            val names = Apps.names(ctx)
            return CommandResult(true, "تم التنفيذ • التطبيقات", "عندك ${names.size} تطبيق: " + names.take(6).joinToString("، "), Gold)
        }

        // Which screens are inside an app
        val screensQ = Regex("(?:شاشات|صفحات)\\s+(.+)").find(text)
        if (screensQ != null) {
            val app = Apps.find(ctx, screensQ.groupValues[1])
            if (app != null) {
                val list = AppKnowledge.screens(ctx, app)
                val names = list.take(6).joinToString("، ") { it.label }
                val said = if (list.isEmpty())
                    "${app.label} مش بيسمح لأي تطبيق تاني يفتح شاشة جواه على طول."
                else "جوه ${app.label} ${list.size} شاشة: $names"
                return CommandResult(true, "تم التنفيذ • شاشات", said, Gold)
            }
        }

        // Open an app
        if (Regex("افتح|شغّل|شغل|ادخل|دخل|روح على|وديني|هاتلي|شوف").containsMatchIn(text)) {
            // «افتح الإعدادات على الواي فاي»: the app, and the screen he wants inside it.
            val inside = Regex(
                "(?:افتحلي|افتح|شغّلي|شغّل|شغل|ادخل|دخل|روح على|وديني)\\s+(.+?)\\s+(?:على|علي|في|جوه|جوا|داخل)\\s+(.+)"
            ).find(text)
            if (inside != null) {
                val appPart = inside.groupValues[1].trim()
                val screenPart = inside.groupValues[2].trim()
                val app = Apps.find(ctx, appPart)
                if (app != null) {
                    val hit = AppKnowledge.openScreen(ctx, app, screenPart)
                    if (hit != null) {
                        return CommandResult(true, "تم التنفيذ • شاشة", "فتحت ${app.label} — ${hit.label}", Success)
                    }
                    // No screen by that name: open the app and look for the words on it.
                    if (Apps.open(ctx, app)) {
                        if (NabdAccessibility.connected()) {
                            val (tok, _) = NabdAccessibility.tapBlocking(screenPart)
                            if (tok) {
                                return CommandResult(true, "تم التنفيذ • شاشة", "فتحت ${app.label} ودوست على «$screenPart»", Success)
                            }
                        }
                        return CommandResult(
                            false, "محتاج خطوة زيادة",
                            "فتحت ${app.label} بس مش لاقي «$screenPart» جواه لوحده. " +
                                if (NabdAccessibility.connected()) "جرّب «اقرا الشاشة» وأنا أقولك اللي فيها."
                                else "شغّل «التحكم في الفون» وأنا أدوّر عليه وأدوس.",
                            Amber
                        )
                    }
                }
            }

            val spoken = text
                .replace(Regex("افتحلي|افتح|شغّلي|شغّل|شغل|ادخل على|ادخل|دخل|روح على|وديني|هاتلي|شوف|تطبيق|برنامج|لي|لى"), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            if (spoken.isBlank()) {
                return CommandResult(false, "تقصد إيه؟", "أفتح إيه؟ قول اسم التطبيق بعد «افتح».", Amber)
            }
            val app = Apps.find(ctx, spoken)
            if (app != null && Apps.open(ctx, app)) {
                return CommandResult(true, "تم التنفيذ • تطبيق", "فتحت " + app.label, Success)
            }
            // «افتح الواي فاي»: he named a screen inside Settings, not an app on the phone.
            val settingsLabel = AppKnowledge.openSettingsScreen(ctx, spoken)
            if (settingsLabel != null) {
                return CommandResult(true, "تم التنفيذ • شاشة", "فتحت إعدادات $settingsLabel", Success)
            }
            // «روح على الواي فاي» while that screen is already open: press the words themselves.
            if (spoken.length >= 3 && NabdAccessibility.connected()) {
                val (tok, _) = NabdAccessibility.tapBlocking(spoken)
                if (tok) {
                    return CommandResult(true, "تم التنفيذ • دوس", "دوست على «$spoken»", Success)
                }
            }
            val all = Apps.all(ctx)
            val near = all.filter {
                Apps.norm(it.label).take(3).let { p -> p.isNotEmpty() && Apps.norm(spoken).contains(p) }
            }.take(3).joinToString("، ") { it.label }
            val hint = if (near.isBlank()) "" else " أقرب حاجة: $near."
            return CommandResult(
                false, "لم أفهم الأمر بدقة",
                "مش لاقي تطبيق اسمه «$spoken». شايف ${all.size} تطبيق على الفون.$hint",
                Danger
            )
        }

        // ---- the phone's own state ----
        if (Regex("البطاريه|البطارية|الشحن|نسبه الشحن").containsMatchIn(text)) {
            return CommandResult(true, "تم التنفيذ • البطارية", Device.battery(ctx), Gold)
        }
        if (Regex("الواي فاي|الوايفاي|الواى فاى|النت|الانترنت|الانترنت|البيانات|الشبكه").containsMatchIn(text)) {
            return CommandResult(true, "تم التنفيذ • الشبكة", Device.net(ctx), Gold)
        }
        if (Regex("الصوت|صوت الفون|المايك").containsMatchIn(text) &&
            Regex("كام|قد ايه|شغال|مكتوم|واطي|عالي|حاله").containsMatchIn(text)
        ) {
            return CommandResult(true, "تم التنفيذ • الصوت", Device.volume(ctx), Gold)
        }
        if (Regex("حاله الفون|اخبار الفون|الفون عامل ايه").containsMatchIn(text)) {
            return CommandResult(true, "تم التنفيذ • حالة الفون", Device.state(ctx), Gold)
        }

        // ---- his notifications ----
        if (Regex("الاشعارات|الإشعارات|اشعارات|إشعارات|في حاجه جديده|ايه الجديد").containsMatchIn(text)) {
            if (Regex("اقفل|امسح|شيل|مسح|قفل").containsMatchIn(text)) {
                if (!NabdNotifications.enabled(ctx)) {
                    return CommandResult(
                        false, "محتاج إذن الإشعارات",
                        "دوس على «إشعارات الفون» في الرئيسية وشغّله مرة واحدة، وبعدها أقدر أقراها وأقفلها.",
                        Danger
                    )
                }
                val ok = NabdNotifications.clearAll()
                return CommandResult(ok, if (ok) "تم التنفيذ • إشعارات" else "مقدرتش", if (ok) "قفلت الإشعارات" else "مقدرتش أقفل الإشعارات", if (ok) Success else Danger)
            }
            if (!NabdNotifications.enabled(ctx)) {
                return CommandResult(
                    false, "محتاج إذن الإشعارات",
                    "دوس على «إشعارات الفون» في الرئيسية وشغّله مرة واحدة، وبعدها أقدر أقولك عندك إيه.",
                    Danger
                )
            }
            val items = NabdNotifications.list(ctx)
            return CommandResult(true, "تم التنفيذ • إشعارات", NabdNotifications.summary(items), Gold)
        }

        // ---- the screen: one step at a time ----
        fun controlOff() = CommandResult(
            false, "محتاج إذن التحكم",
            "التحكم في الفون مش متشغّل. دوس على «التحكم في الفون» في الرئيسية وشغّله مرة واحدة.", Danger
        )

        if (Regex("اقرا الشاشة|اقرالي الشاشة|الشاشة فيها ايه|ايه اللي على الشاشة").containsMatchIn(text)) {
            if (!NabdAccessibility.connected()) return controlOff()
            val items = NabdAccessibility.readScreenBlocking()
            val words = items.mapNotNull { it.text.ifBlank { it.desc } }
                .filter { it.isNotBlank() }.distinct().take(6)
            val said = if (words.isEmpty()) "الشاشة مفيهاش كلام" else "على الشاشة: " + words.joinToString("، ")
            return CommandResult(true, "تم التنفيذ • الشاشة", said, Gold)
        }

        if (Regex("(^|\\s)(انزل|نزل|تحت)(\\s|$)").containsMatchIn(text)) {
            if (!NabdAccessibility.connected()) return controlOff()
            val (ok, msg) = NabdAccessibility.scrollBlocking(true)
            return CommandResult(ok, if (ok) "تم التنفيذ • نزول" else "مقدرتش أنزل", msg, if (ok) Success else Danger)
        }

        if (Regex("(^|\\s)(اطلع|فوق|ارفع)(\\s|$)").containsMatchIn(text)) {
            if (!NabdAccessibility.connected()) return controlOff()
            val (ok, msg) = NabdAccessibility.scrollBlocking(false)
            return CommandResult(ok, if (ok) "تم التنفيذ • طلوع" else "مقدرتش أطلع", msg, if (ok) Success else Danger)
        }

        // «استنى لحد ما ... يظهر»
        val wait = Regex("^(?:استنى|استنّى|انتظر|استنا)\\s+(?:لحد ما\\s+|لما\\s+|حتى\\s+)?(.+?)\\s*(?:يظهر|تظهر|تطلع|يطلع)?$").find(text)
        if (wait != null && wait.groupValues[1].isNotBlank()) {
            if (!NabdAccessibility.connected()) return controlOff()
            val target = wait.groupValues[1].trim()
            val (ok, msg) = NabdAccessibility.waitForBlocking(target, 10_000)
            return CommandResult(ok, if (ok) "تم التنفيذ • استنى" else "مجاش", msg, if (ok) Success else Amber)
        }

        // «اكتب ...» or «اكتب في خانة البحث ...»
        val write = Regex("^(?:اكتبلي|اكتب|أكتب)\\s+(.+)$").find(text)
        if (write != null) {
            if (!NabdAccessibility.connected()) return controlOff()
            val body = write.groupValues[1].trim()
            val inField = Regex("^في\\s+(.+?)\\s+(.+)$").find(body)
            val where = inField?.groupValues?.get(1)?.trim().orEmpty()
            val what = inField?.groupValues?.get(2)?.trim() ?: body
            if (what.isBlank()) {
                return CommandResult(false, "تقصد إيه؟", "أكتب إيه؟ قول «اكتب مرحبا».", Amber)
            }
            val (ok, msg) = NabdAccessibility.typeTextBlocking(where, what)
            return CommandResult(ok, if (ok) "تم التنفيذ • كتابة" else "مقدرتش أكتب", msg, if (ok) Success else Danger)
        }

        if (Regex("(^|\\s)(ارجع|رجوع)(\\s|$)").containsMatchIn(text)) {
            if (!NabdAccessibility.connected()) return controlOff()
            val (ok, msg) = NabdAccessibility.backBlocking()
            return CommandResult(ok, if (ok) "تم التنفيذ • رجوع" else "مقدرتش أرجع", msg, if (ok) Success else Danger)
        }

        val tapMatch = Regex("(?:دوس|اضغط|المس)\\s*(?:على|علي|ف)\\s*(.+)").find(text)
        if (tapMatch != null) {
            if (!NabdAccessibility.connected()) return controlOff()
            val target = tapMatch.groupValues[1].trim()
            val (ok, msg) = NabdAccessibility.tapBlocking(target)
            return CommandResult(ok, if (ok) "تم التنفيذ • دوس" else "مقدرتش أدوس", msg, if (ok) Success else Danger)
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

        // Whatever is left, he may have taught it himself: do exactly what he showed once.
        Lessons.get(ctx, text)?.let { known ->
            if (NabdAccessibility.connected()) {
                val (ok, msg) = NabdAccessibility.runLesson(known)
                return CommandResult(
                    ok, if (ok) "تم التنفيذ • من اللي علّمتني" else "مقدرتش",
                    msg, if (ok) Success else Danger
                )
            }
        }
        if (text.split(Regex("\\s+")).size <= 1) {
            return CommandResult(
                false, "تقصد إيه؟",
                "مش فاهم «$text» لوحدها. قول مثلاً: دفعت 50 جنيه قهوة، أو افتح واتساب.",
                Amber, learn = text
            )
        }
        return CommandResult(
            false, "لم أفهم الأمر بدقة",
            "جرّب: دفعت 150 جنيه قهوة، أو فكرني بكرة الساعة 9",
            Danger, learn = text
        )
    }

    // ---- one way in -------------------------------------------------------

    /**
     * A sentence is answered here when it can be, in the order that costs him the least: what it
     * can say itself, then several things in one breath, then the command layer that was already
     * there, then the wider reading of what he said, and only after all of that a question —
     * never a guess, and never a silence.
     */
    private fun route(raw: String): CommandResult {
        val text = digits(raw.trim())
        if (text.isEmpty()) {
            return CommandResult(false, "لم أفهم الأمر بدقة", "اكتب أو قول أمرك تاني", Danger)
        }
        val knows: (String) -> Boolean = { name -> name.isNotBlank() && Apps.find(ctx, name) != null }
        val whole = Egyptian.parse(text, knows)

        // 1. Talk that needs nothing but words: no model, no network, no wait.
        if (whole.spokenOnly) return smallTalk(whole)

        // 2. Three things in one breath: three steps, in his order.
        if (Egyptian.isMulti(text, knows)) return runPlan(text, knows)

        // 3. Everything the command layer already understood, untouched.
        val one = dispatchOne(text)
        if (one.ok) return one

        // 4. The wider reading: more phrasings, half sentences, the same request five ways.
        if (whole.known) return perform(whole)

        // 5. A command it can see the shape of but not the middle: one clear question.
        Egyptian.guess(text)?.let { question ->
            return CommandResult(true, "محتاج أعرف", question, Amber)
        }
        return one
    }

    /**
     * One sentence, several things to do, in the order he said them. It stops at the first step
     * that does not land and says which one it was, instead of carrying on as if nothing broke.
     */
    private fun runPlan(text: String, knows: (String) -> Boolean): CommandResult {
        val steps = Egyptian.plan(text, knows)
        if (steps.isEmpty()) {
            return CommandResult(false, "لم أفهم الأمر بدقة", "مش قادر أقسم الجملة دي لخطوات.", Danger, learn = text)
        }
        val lines = ArrayList<String>()
        for ((index, step) in steps.withIndex()) {
            val r = perform(step)
            lines.add("${index + 1}) ${r.detail}")
            if (!r.ok) {
                return CommandResult(
                    false, "وقفت عند الخطوة ${index + 1}",
                    lines.joinToString("\n"), Amber
                )
            }
            val settles = step.kind == Egyptian.Kind.OPEN_APP ||
                step.kind == Egyptian.Kind.OPEN_SCREEN || step.kind == Egyptian.Kind.TAP
            if (settles && index < steps.lastIndex) runCatching { Thread.sleep(SETTLE_MS) }
        }
        val title = if (steps.size == 1) "تم التنفيذ" else "تم التنفيذ • ${steps.size} خطوات"
        return CommandResult(true, title, lines.joinToString("\n"), Success)
    }

    /** Everything the wider reading can carry out, one step at a time. */
    private fun perform(step: Egyptian.Step): CommandResult = when (step.kind) {
        Egyptian.Kind.HELLO, Egyptian.Kind.THANKS, Egyptian.Kind.WHO_AM_I,
        Egyptian.Kind.CAPABILITY, Egyptian.Kind.GOODBYE -> smallTalk(step)
        Egyptian.Kind.OPEN_APP -> openApp(step.target)
        Egyptian.Kind.OPEN_SCREEN -> openScreen(step.target, step.extra)
        Egyptian.Kind.TAP -> tapOn(step.target)
        Egyptian.Kind.TYPE -> typeInto(step.target, step.extra)
        Egyptian.Kind.SCROLL_DOWN -> onScreen("نزول") { NabdAccessibility.scrollBlocking(true) }
        Egyptian.Kind.SCROLL_UP -> onScreen("طلوع") { NabdAccessibility.scrollBlocking(false) }
        Egyptian.Kind.BACK -> onScreen("رجوع") { NabdAccessibility.backBlocking() }
        Egyptian.Kind.READ_SCREEN -> readScreenNow()
        Egyptian.Kind.WAIT_FOR -> waitForWords(step.target)
        Egyptian.Kind.TIMER -> startTimer(step.original)
        Egyptian.Kind.REMIND -> addReminder(step.original)
        Egyptian.Kind.EXPENSE -> addExpense(step.original)
        Egyptian.Kind.TASK -> addTaskNow(step.original)
        Egyptian.Kind.CALL -> placeCall(step.original)
        Egyptian.Kind.WHATSAPP -> openWhatsAppNow(step.original)
        Egyptian.Kind.NOTIFS -> readNotifications()
        Egyptian.Kind.CLEAR_NOTIFS -> clearNotifications()
        Egyptian.Kind.DEVICE -> deviceState(step.target)
        Egyptian.Kind.APPS -> listApps()
        Egyptian.Kind.SCREENS -> listScreens(step.target)
        Egyptian.Kind.UNKNOWN -> unknown(step.original)
    }

    // ---- the steps themselves --------------------------------------------

    /** A question with a pick, never a guess: the nearest names the phone really has. */
    private fun askWhich(name: String): CommandResult {
        val want = Apps.squash(name)
        val near = Apps.all(ctx)
            .filter { a ->
                val s = Apps.squash(a.label)
                want.isNotEmpty() && s.isNotEmpty() &&
                    (s.startsWith(want.take(2)) || want.startsWith(s.take(2)))
            }
            .take(3)
            .joinToString(" ولا ") { it.label }
        val detail = if (near.isBlank()) {
            "مش لاقي تطبيق اسمه «$name». قول الاسم زي ما هو مكتوب على الأيقونة."
        } else {
            "مش لاقي «$name». تقصد $near؟"
        }
        return CommandResult(true, "محتاج أعرف", detail, Amber)
    }

    private fun openApp(name: String): CommandResult {
        if (name.isBlank()) return CommandResult(true, "محتاج أعرف", "أفتح إيه؟ قول «افتح» وبعدها اسم التطبيق.", Amber)
        val app = Apps.find(ctx, name) ?: return askWhich(name)
        if (!Apps.open(ctx, app)) {
            return CommandResult(false, "مقدرتش أفتح", "لقيت ${app.label} بس مش راضي يفتح.", Danger)
        }
        return CommandResult(true, "تم التنفيذ • تطبيق", "فتحت ${app.label}", Success)
    }

    /** «افتح الإعدادات على الواي فاي»: the app, and the screen he wants inside it. */
    private fun openScreen(appName: String, screen: String): CommandResult {
        val wanted = screen.ifBlank { appName }
        if (wanted.isBlank()) {
            return CommandResult(true, "محتاج أعرف", "أفتح أنهي شاشة؟ قول مثلاً «الواي فاي».", Amber)
        }
        if (appName.isBlank()) {
            val label = AppKnowledge.openSettingsScreen(ctx, wanted)
            if (label != null) return CommandResult(true, "تم التنفيذ • شاشة", "فتحت إعدادات $label", Success)
            return askWhich(wanted)
        }
        val app = Apps.find(ctx, appName) ?: return askWhich(appName)
        val hit = AppKnowledge.openScreen(ctx, app, wanted)
        if (hit != null) {
            return CommandResult(true, "تم التنفيذ • شاشة", "فتحت ${app.label} — ${hit.label}", Success)
        }
        if (!Apps.open(ctx, app)) {
            return CommandResult(false, "مقدرتش أفتح", "لقيت ${app.label} بس مش راضي يفتح.", Danger)
        }
        if (NabdAccessibility.connected()) {
            val (tok, msg) = NabdAccessibility.tapBlocking(wanted)
            if (tok) return CommandResult(true, "تم التنفيذ • شاشة", "فتحت ${app.label} ودوست على «$wanted»", Success)
            return CommandResult(
                false, "محتاج خطوة زيادة",
                "فتحت ${app.label} بس مش لاقي «$wanted» جواه. $msg", Amber
            )
        }
        return CommandResult(
            true, "تم التنفيذ • تطبيق",
            "فتحت ${app.label}. شغّل «التحكم في الفون» عشان أدوس على «$wanted» لوحده.", Amber
        )
    }

    private fun tapOn(target: String): CommandResult {
        if (target.isBlank()) {
            return CommandResult(true, "محتاج أعرف", "أدوس على إيه؟ قول «دوس على» وبعدها الكلمة اللي على الشاشة.", Amber)
        }
        if (!NabdAccessibility.connected()) return controlOff()
        val (ok, msg) = NabdAccessibility.tapBlocking(target)
        return CommandResult(ok, if (ok) "تم التنفيذ • دوس" else "مقدرتش أدوس", msg, if (ok) Success else Danger)
    }

    private fun typeInto(where: String, what: String): CommandResult {
        if (what.isBlank()) {
            return CommandResult(true, "محتاج أعرف", "أكتب إيه؟ قول «اكتب» وبعدها الكلام.", Amber)
        }
        if (!NabdAccessibility.connected()) return controlOff()
        val (ok, msg) = NabdAccessibility.typeTextBlocking(where, what)
        return CommandResult(ok, if (ok) "تم التنفيذ • كتابة" else "مقدرتش أكتب", msg, if (ok) Success else Danger)
    }

    /** Scrolling and going back: the same guard, the same answer shape. */
    private fun onScreen(label: String, action: () -> Pair<Boolean, String>): CommandResult {
        if (!NabdAccessibility.connected()) return controlOff()
        val (ok, msg) = action()
        return CommandResult(
            ok, if (ok) "تم التنفيذ • $label" else "مقدرتش",
            msg, if (ok) Success else Danger
        )
    }

    private fun controlOff() = CommandResult(
        false, "محتاج إذن التحكم",
        "التحكم في الفون مش متشغّل. دوس على «التحكم في الفون» في الرئيسية وشغّله مرة واحدة.", Danger
    )

    private fun readScreenNow(): CommandResult {
        if (!NabdAccessibility.connected()) return controlOff()
        val items = NabdAccessibility.readScreenBlocking()
        val words = items.mapNotNull { it.text.ifBlank { it.desc } }
            .filter { it.isNotBlank() }.distinct().take(6)
        val said = if (words.isEmpty()) "الشاشة مفيهاش كلام" else "على الشاشة: " + words.joinToString("، ")
        return CommandResult(true, "تم التنفيذ • الشاشة", said, Gold)
    }

    private fun waitForWords(target: String): CommandResult {
        if (target.isBlank()) {
            return CommandResult(true, "محتاج أعرف", "أستنى إيه يظهر؟ قول «استنى» وبعدها الكلمة.", Amber)
        }
        if (!NabdAccessibility.connected()) return controlOff()
        val (ok, msg) = NabdAccessibility.waitForBlocking(target, 10_000)
        return CommandResult(ok, if (ok) "تم التنفيذ • استنى" else "مجاش", msg, if (ok) Success else Amber)
    }

    // ---- the things he adds up -------------------------------------------

    private fun startTimer(text: String): CommandResult {
        val secs = parseDuration(text)
            ?: return CommandResult(
                true, "محتاج أعرف",
                "المؤقت كام دقيقة؟ قول مثلاً: تايمر 3 دقايق للشاي.", Amber
            )
        val name = if (text.contains("شاي")) "مؤقت الشاي" else "مؤقت نَبْض"
        timer.start(secs, name)
        val mins = if (secs % 60 == 0) "${secs / 60} دقائق" else "$secs ثانية"
        return CommandResult(true, "تم التنفيذ • تايمر", "تم تشغيل مؤقت لمدة $mins", GoldLight)
    }

    private fun addReminder(text: String): CommandResult {
        val at = parseWhen(text)
        val title = cleanReminderTitle(text)
        val id = store.addRem(title, labelFor(at), at)
        Reminders.schedule(ctx, id, title, at)
        return CommandResult(true, "تم التنفيذ • تذكير", "تذكير: $title — ${labelFor(at)}", Amber, undo = {
            store.delete("rem", id)
            Reminders.cancel(ctx, id)
        })
    }

    private fun addExpense(text: String): CommandResult {
        val amount = parseAmount(text)
            ?: return CommandResult(true, "محتاج أعرف", "دفعت كام؟ قول مثلاً: دفعت 50 جنيه بنزين.", Amber)
        val cat = category(text)
        val note = text.replace(Regex("دفعت|صرفت|اشتريت|جنيه|ج\\.م|بـ|على|في|\\d+"), " ")
            .replace(Regex("\\s+"), " ").trim().ifEmpty { cat }
        val id = store.addTx(amount, note, cat)
        return CommandResult(true, "تم التنفيذ • مصروف", "مصروف $amount ج.م — $cat", Danger, undo = {
            store.delete("tx", id)
        })
    }

    private fun addTaskNow(text: String): CommandResult {
        val title = text.replace(Regex("ضيف مهمة|ضيفلي|ضيف|مهمة|عاجل|ضروري|لازم"), " ")
            .replace(Regex("\\s+"), " ").trim().ifEmpty { text }
        val high = Regex("عاجل|ضروري").containsMatchIn(text)
        val id = store.addTask(title, high)
        return CommandResult(true, "تم التنفيذ • مهمة", "مهمة: $title", Gold, undo = {
            store.delete("task", id)
        })
    }

    private fun placeCall(text: String): CommandResult {
        val phone = Regex("(\\+?\\d[\\d ]{6,})").find(text)?.groupValues?.get(1)?.replace(" ", "")
        if (phone == null) {
            return CommandResult(true, "محتاج أعرف", "أكلّم أنهي رقم؟ قول «اتصل بـ 01…».", Amber)
        }
        call(phone)
        return CommandResult(true, "تم التنفيذ • اتصال", "فاتح الاتصال بـ $phone", Success)
    }

    private fun openWhatsAppNow(text: String): CommandResult {
        val number = Regex("(\\+?\\d[\\d ]{6,})").find(text)?.groupValues?.get(1)?.replace(" ", "")
        return if (openWhatsApp(number)) {
            CommandResult(true, "تم التنفيذ • واتساب", "فتحت واتساب", Success)
        } else {
            CommandResult(false, "لم أفهم الأمر بدقة", "واتساب مش متثبت على الجهاز", Danger)
        }
    }

    // ---- the phone's own state -------------------------------------------

    private fun readNotifications(): CommandResult {
        if (!NabdNotifications.enabled(ctx)) {
            return CommandResult(
                false, "محتاج إذن الإشعارات",
                "دوس على «إشعارات الفون» في الرئيسية وشغّله مرة واحدة، وبعدها أقدر أقولك عندك إيه.",
                Danger
            )
        }
        val items = NabdNotifications.list(ctx)
        return CommandResult(true, "تم التنفيذ • إشعارات", NabdNotifications.summary(items), Gold)
    }

    private fun clearNotifications(): CommandResult {
        if (!NabdNotifications.enabled(ctx)) {
            return CommandResult(
                false, "محتاج إذن الإشعارات",
                "دوس على «إشعارات الفون» في الرئيسية وشغّله مرة واحدة، وبعدها أقدر أقفلها.",
                Danger
            )
        }
        val ok = NabdNotifications.clearAll()
        return CommandResult(
            ok, if (ok) "تم التنفيذ • إشعارات" else "مقدرتش",
            if (ok) "قفلت الإشعارات" else "مقدرتش أقفل الإشعارات",
            if (ok) Success else Danger
        )
    }

    private fun deviceState(what: String): CommandResult = when (what) {
        "بطاريه" -> CommandResult(true, "تم التنفيذ • البطارية", Device.battery(ctx), Gold)
        "شبكه" -> CommandResult(true, "تم التنفيذ • الشبكة", Device.net(ctx), Gold)
        "صوت" -> CommandResult(true, "تم التنفيذ • الصوت", Device.volume(ctx), Gold)
        else -> CommandResult(true, "تم التنفيذ • حالة الفون", Device.state(ctx), Gold)
    }

    private fun listApps(): CommandResult {
        val names = Apps.names(ctx)
        return CommandResult(
            true, "تم التنفيذ • التطبيقات",
            "عندك ${names.size} تطبيق: " + names.take(6).joinToString("، "), Gold
        )
    }

    private fun listScreens(appName: String): CommandResult {
        val app = Apps.find(ctx, appName) ?: return askWhich(appName)
        val list = AppKnowledge.screens(ctx, app)
        val said = if (list.isEmpty()) {
            "${app.label} مش بيسمح لأي تطبيق تاني يفتح شاشة جواه على طول."
        } else {
            "جوه ${app.label} ${list.size} شاشة: " + list.take(6).joinToString("، ") { it.label }
        }
        return CommandResult(true, "تم التنفيذ • شاشات", said, Gold)
    }

    private fun unknown(text: String): CommandResult {
        Egyptian.guess(text)?.let { return CommandResult(true, "محتاج أعرف", it, Amber) }
        return CommandResult(
            false, "لم أفهم الأمر بدقة",
            "مش عارف أعمل «$text». قولها بطريقة تانية وأنا أحاول.",
            Danger, learn = text
        )
    }

    /** Greetings and the questions about itself: said here, so they cost no round trip at all. */
    private fun smallTalk(step: Egyptian.Step): CommandResult {
        val said = when (step.kind) {
            Egyptian.Kind.HELLO -> when {
                step.original.contains("صباح") -> "صباح الفل يا معاذ. أنا سامعك."
                step.original.contains("مساء") -> "مساء الفل يا معاذ. أنا معاك."
                step.original.contains("ازيك") -> "أنا تمام، وأنت؟ أنا سامعك."
                else -> "أهلاً يا معاذ. أنا سامعك."
            }
            Egyptian.Kind.THANKS -> "العفو يا معاذ. أي حاجة تانية؟"
            Egyptian.Kind.WHO_AM_I ->
                "أنا نَبْض، مساعدك على التليفون. بأسمع أمرك وبعمله على الشاشة."
            Egyptian.Kind.CAPABILITY ->
                "بفتح التطبيقات وشاشات الإعدادات، بدوس وأكتب وأنزل الشاشة، بأقرا اللي عليها، " +
                    "وبأشغّل مؤقتات وتذكيرات وبأسجّل مصاريفك ومهامك. ولو مش عارف حاجة بسألك."
            else -> "تحت أمرك يا معاذ."
        }
        return CommandResult(true, "نَبْض", said, GoldLight)
    }

    // ---- parsing ---------------------------------------------------------

    /** null when he did not say how long. */
    private fun parseDuration(text: String): Int? {
        Regex("(\\d+)\\s*(دقيقة|دقايق|دقائق|د)").find(text)?.let { return it.groupValues[1].toInt() * 60 }
        Regex("(\\d+)\\s*(ثانية|ثواني|ث)").find(text)?.let { return it.groupValues[1].toInt() }
        Regex("(\\d+)\\s*(ساعة|ساعات|س)").find(text)?.let { return it.groupValues[1].toInt() * 3600 }
        if (text.contains("نص ساعة")) return 30 * 60
        if (text.contains("ربع ساعة")) return 15 * 60
        wordsNumber(text)?.let { n -> return if (text.contains("ساعة")) n * 3600 else n * 60 }
        Regex("(\\d+)").find(text)?.let { return it.groupValues[1].toInt() * 60 }
        return null
    }

    /** null when he did not say a number: a made-up amount is worse than a question. */
    private fun parseAmount(text: String): Int? {
        wordsNumber(text)?.let { return it }
        Regex("(\\d+)").find(text)?.let { return it.groupValues[1].toInt() }
        return null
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
        // «بعد ساعة» and «بعد ربع ساعة» are relative to now, not to nine in the morning.
        if (text.contains("بعد")) {
            val n = Numbers.toInt(text) ?: 0
            val minutes = when {
                text.contains("نص ساعة") -> 30
                text.contains("ربع ساعة") -> 15
                text.contains("ساعة") -> if (n > 0) n * 60 else 60
                text.contains("دقيقة") || text.contains("دقيقه") -> if (n > 0) n else 1
                else -> 0
            }
            if (minutes > 0) return now + minutes * 60_000L
        }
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
