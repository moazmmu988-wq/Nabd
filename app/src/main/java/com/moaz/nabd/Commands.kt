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
import org.json.JSONArray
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

    /** A reminder with its own «أجّل» button, wired back to the same alarm. */
    fun reminder(ctx: Context, id: Long, title: String): Notification {
        ensure(ctx)
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val later = PendingIntent.getBroadcast(
            ctx, (id.toInt() * 31) + 7,
            Intent(ctx, ReminderReceiver::class.java)
                .putExtra("title", title)
                .putExtra("id", id)
                .putExtra("snooze", true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val b = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            Notification.Builder(ctx, CHANNEL) else @Suppress("DEPRECATION") Notification.Builder(ctx)
        @Suppress("DEPRECATION")
        val action = Notification.Action.Builder(
            android.R.drawable.ic_popup_reminder, "أجّل ١٠ دقايق", later
        ).build()
        return b.setSmallIcon(android.R.drawable.ic_lock_idle_alarm)
            .setContentTitle("نَبْض")
            .setContentText(title)
            .setContentIntent(open)
            .setAutoCancel(true)
            .addAction(action)
            .build()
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
            ctx, id.toInt(),
            Intent(ctx, ReminderReceiver::class.java).putExtra("title", title).putExtra("id", id),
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

/**
 * The reminder, and the button that puts it off. «أجّل ١٠ دقايق» re-arms the same alarm ten
 * minutes later instead of making him set the whole thing again by voice.
 */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val title = intent.getStringExtra("title") ?: "تذكير من نَبْض"
        val id = intent.getLongExtra("id", title.hashCode().toLong())
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (intent.getBooleanExtra("snooze", false)) {
            val at = System.currentTimeMillis() + SNOOZE_MS
            Reminders.schedule(ctx, id, title, at)
            nm?.notify(SNOOZE_ID, Notify.build(ctx, "نَبْض", "تمام، هفكّرك تاني بعد ١٠ دقايق"))
            return
        }
        nm?.notify(id.hashCode(), Notify.reminder(ctx, id, title))
    }

    private companion object {
        const val SNOOZE_MS = 10 * 60_000L
        const val SNOOZE_ID = 78
    }
}

/** One timer, the way the home screen draws it. */
data class NabdTimer(
    val id: Long,
    val label: String,
    val remaining: Int,
    val total: Int,
    val paused: Boolean,
    val running: Boolean
)

/**
 * أكتر من مؤقت في نفس الوقت، كل واحد باسمه.
 *
 * It used to be one timer: a second one silently killed the first, so «تايمر ٥ دقايق للشاي» then
 * «تايمر ٢٠ دقيقة للفرن» left only the oven. Now each has its own id, its own name, its own end,
 * and the notification says which one finished. The seven names the home card already uses still
 * work and point at the timer on show, so nothing on that screen had to change to keep drawing.
 */
class TimerController(private val ctx: Context, private val store: Store) {

    private class Entry(
        val id: Long,
        val label: String,
        val total: Int,
        var endAt: Long,
        var remaining: Int,
        var paused: Boolean
    )

    private val entries = ArrayList<Entry>()

    /** The list itself, for a screen that wants to draw every timer. */
    var timers by mutableStateOf<List<NabdTimer>>(emptyList())
        private set

    // ---- the single card: the timer on show ----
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

    init {
        load()
    }

    /** A new timer. The ones already running keep running. */
    /**
     * The saved list is the only truth. The orb and the app each hold a TimerController, and
     * before this one of them could overwrite the other's timers with a stale copy - which is
     * why a timer that was running answered «مفيش مؤقت شغال».
     */
    private fun reload() {
        val raw = runCatching { store.loadTimer() }.getOrNull()
        val fresh = ArrayList<Entry>()
        val arr = raw?.optJSONArray("list")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                fresh.add(
                    Entry(
                        o.optLong("id", i.toLong()),
                        o.optString("label", "مؤقت نَبْض"),
                        o.optInt("total"),
                        o.optLong("endAt"),
                        o.optInt("remaining"),
                        o.optBoolean("paused")
                    )
                )
            }
        } else if (raw != null && raw.has("total")) {
            fresh.add(
                Entry(
                    1L, raw.optString("label", "مؤقت نَبْض"), raw.optInt("total"),
                    raw.optLong("endAt"), raw.optInt("remaining"), raw.optBoolean("paused")
                )
            )
        }
        entries.clear()
        entries.addAll(fresh)
    }

    fun start(secs: Int, name: String): Long {
        reload()
        val id = System.currentTimeMillis() + entries.size
        entries.add(Entry(id, name, secs, System.currentTimeMillis() + secs * 1000L, secs, false))
        persist()
        refresh()
        runCatching { TimerService.start(ctx) }
        return id
    }

    fun pause(id: Long) {
        reload()
        val e = entries.firstOrNull { it.id == id } ?: return
        if (e.paused) return
        e.remaining = left(e)
        e.paused = true
        persist()
        refresh()
    }

    fun resume(id: Long) {
        reload()
        val e = entries.firstOrNull { it.id == id } ?: return
        if (!e.paused) return
        e.endAt = System.currentTimeMillis() + e.remaining * 1000L
        e.paused = false
        persist()
        refresh()
        runCatching { TimerService.start(ctx) }
    }

    fun cancel(id: Long) {
        reload()
        entries.removeAll { it.id == id }
        persist()
        refresh()
        if (entries.isEmpty()) runCatching { TimerService.stop(ctx) }
    }

    fun tick() {
        reload()
        if (entries.isEmpty()) {
            refresh()
            return
        }
        val now = System.currentTimeMillis()
        val finished = ArrayList<Entry>()
        for (e in entries) {
            if (e.paused) continue
            val rest = ((e.endAt - now) / 1000).toInt().coerceAtLeast(0)
            e.remaining = rest
            if (rest == 0) finished.add(e)
        }
        if (finished.isNotEmpty()) {
            val nm = ctx.getSystemService(NotificationManager::class.java)
            for (e in finished) {
                nm?.notify(e.id.toInt(), Notify.build(ctx, "نَبْض", e.label + " خلص"))
                entries.remove(e)
            }
            persist()
            if (entries.isEmpty()) runCatching { TimerService.stop(ctx) }
        }
        refresh()
    }

    // ---- the seven names the existing card uses: whichever timer is on show ----

    private fun shown(): NabdTimer? = timers.firstOrNull { it.running } ?: timers.firstOrNull()

    fun togglePause() {
        val s = shown() ?: return
        if (s.paused) resume(s.id) else pause(s.id)
    }

    fun cancel() {
        val s = shown() ?: return
        cancel(s.id)
    }

    /** The orb answers without the screen's one-second loop, so it asks the saved list itself. */
    fun refreshNow() {
        reload()
        refresh()
    }

    /** «كمّل التايمر»: the paused one on show carries on from where it stopped. */
    fun resumeShown(): NabdTimer? {
        reload()
        refresh()
        val s = timers.firstOrNull { it.paused } ?: return null
        resume(s.id)
        return s
    }

    private fun left(e: Entry): Int =
        ((e.endAt - System.currentTimeMillis()) / 1000).toInt().coerceAtLeast(0)

    private fun refresh() {
        val list = entries.map { e ->
            NabdTimer(
                e.id, e.label,
                if (e.paused) e.remaining else left(e),
                e.total, e.paused, !e.paused
            )
        }.sortedWith(compareBy<NabdTimer> { if (it.running) 0 else 1 }.thenBy { it.remaining })
        timers = list
        val show = list.firstOrNull { it.running } ?: list.firstOrNull()
        if (show == null) {
            total = 0
            remaining = 0
            paused = false
            running = false
            label = "مؤقت نَبْض"
        } else {
            total = show.total
            remaining = show.remaining
            paused = show.paused
            running = true
            label = show.label
        }
    }

    private fun persist() {
        val arr = JSONArray()
        for (e in entries) {
            arr.put(
                JSONObject()
                    .put("id", e.id).put("label", e.label).put("total", e.total)
                    .put("endAt", e.endAt).put("remaining", e.remaining).put("paused", e.paused)
            )
        }
        store.saveTimer(JSONObject().put("list", arr).toString())
    }

    private fun load() {
        val raw = runCatching { store.loadTimer() }.getOrNull() ?: return
        val arr = raw.optJSONArray("list")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val e = Entry(
                    o.optLong("id", i.toLong()),
                    o.optString("label", "مؤقت نَبْض"),
                    o.optInt("total"),
                    o.optLong("endAt"),
                    o.optInt("remaining"),
                    o.optBoolean("paused")
                )
                if (!e.paused) {
                    e.remaining = left(e)
                    // It finished while the app was closed: nothing to count down.
                    if (e.remaining == 0) continue
                }
                entries.add(e)
            }
        } else if (raw.has("total")) {
            // The single-timer shape written by the version before this one.
            entries.add(
                Entry(
                    1L, raw.optString("label", "مؤقت نَبْض"), raw.optInt("total"),
                    raw.optLong("endAt"), raw.optInt("remaining"), raw.optBoolean("paused")
                )
            )
        }
        refresh()
        if (entries.any { !it.paused }) runCatching { TimerService.start(ctx) }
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

        /** «الجمعة الجاية» needs the day's number in the calendar, not a name to compare. */
        val WEEKDAYS = mapOf(
            "الاحد" to Calendar.SUNDAY,
            "الاتنين" to Calendar.MONDAY,
            "التلات" to Calendar.TUESDAY,
            "الاربع" to Calendar.WEDNESDAY,
            "الخميس" to Calendar.THURSDAY,
            "الجمعه" to Calendar.FRIDAY,
            "السبت" to Calendar.SATURDAY
        )
    }

    init {
        // The model is told the time, what he taught the app, and how he likes to be answered.
        runCatching { Gemini.attach(ctx) }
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

    /**
     * The loop, when there is one and he switched it on.
     *
     * Null means «no loop here», and the caller carries on with the router: an app without the
     * port behaves exactly as it does today, and an app with the port but with the switch off does
     * too. Every step the loop takes is written to the log, so a wrong step can be traced to it.
     */
    private fun runGoal(text: String, goal: AgentGate.Decision.Goal): CommandResult? {
        val loop = AgentLoops.installed ?: return null
        if (!AgentPrefs.on(ctx)) return null
        if (!NabdAccessibility.connected()) return controlOff()
        NabdLog.record(ctx, "هدف", text + " · " + goal.why)
        val out = try {
            loop.run(text, goal.why, NabdPhone(ctx), goal.budget) { said ->
                NabdLog.record(ctx, "خطوة", said)
            }
        } catch (t: Throwable) {
            AgentOutcome.Failed(t.message ?: t.javaClass.simpleName)
        }
        return when (out) {
            is AgentOutcome.Done -> CommandResult(true, "تم التنفيذ • خطوات", out.said, Success)
            is AgentOutcome.Blocked ->
                CommandResult(true, "محتاج أعرف", out.question.ifBlank { out.why }, Amber)
            is AgentOutcome.Failed -> CommandResult(false, "مقدرتش أكمّلها", out.why, Danger)
        }
    }

    /** The loop's own switch. Off by default, and honest when there is nothing to switch on. */
    private fun agentSwitch(on: Boolean): CommandResult {
        if (on && AgentLoops.installed == null) {
            return CommandResult(
                false, "مش متاح",
                "العقل الحر لسه مش متثبت في النسخة دي، فهفضل أشتغل بالأوامر اللي فاهمها.",
                Amber
            )
        }
        AgentPrefs.set(ctx, on)
        return CommandResult(
            true, "تم التنفيذ • العقل الحر",
            if (on) "شغّلت العقل الحر" else "قفلت العقل الحر، هرجع للأوامر المباشرة",
            Success
        )
    }

    private fun dispatchOne(raw: String): CommandResult {
        val text = digits(raw.trim())
        if (text.isEmpty()) return CommandResult(false, "لم أفهم الأمر بدقة", "اكتب أو قول أمرك تاني", Danger)

        // The agent loop's switch: off by default, and it says so when there is nothing to switch.
        if (Regex("فعّل العقل الحر|شغل العقل الحر|شغّل العقل الحر").containsMatchIn(text)) {
            return agentSwitch(true)
        }
        if (Regex("اقفل العقل الحر|بطل العقل الحر|اقفل العقل").containsMatchIn(text)) {
            return agentSwitch(false)
        }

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
        if (Regex("فكرني|ذكرني|فكّرني|معاد|ميعاد|تذكير|نبهني|افتكرني").containsMatchIn(text)) {
            val at = parseWhen(text)
                ?: return CommandResult(
                    true, "محتاج أعرف",
                    "أفكّرك امتى؟ قول «بكرة الساعة 9» أو «بعد ساعة».", Amber
                )
            val title = cleanReminderTitle(text)
            if (title.isBlank()) {
                return CommandResult(
                    true, "محتاج أعرف",
                    "أفكّرك بإيه؟ قول «فكرني بكرة الساعة 9 أجيب دوا».", Amber
                )
            }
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
            val title = text.replace(Regex("ضيف مهمة|ضيف|مهمة|مهمه|عاجل|ضروري|لازم"), " ")
                .replace(Regex("\\s+"), " ").trim()
            if (title.isBlank()) {
                return CommandResult(true, "محتاج أعرف", "المهمة إيه؟ قول «ضيف مهمة مراجعة».", Amber)
            }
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

        // 0. A sentence he already corrected once means the same thing it meant then.
        Synonyms.step(ctx, text)?.let { known ->
            if (known.kind != Egyptian.Kind.CORRECTION) return done(perform(known), text)
        }
        val whole = Egyptian.parse(text, knows)

        // 1. Talk that needs nothing but words: no model, no network, no wait.
        if (whole.spokenOnly) return smallTalk(whole)
        if (whole.kind == Egyptian.Kind.CORRECTION) return done(handleCorrection(whole.target), text)
        if (whole.kind == Egyptian.Kind.REPEAT) return repeatLast()

        // 1.5 A goal that needs steps on the phone: the seam in AgentSeam.kt. It fires only when
        // the loop is installed and he switched it on, and only for a sentence no single command
        // can answer - the rule is written down in AgentGate.decide. With nothing installed the
        // gate says «one command» and this line changes nothing at all.
        val gate = AgentGate.decide(
            text,
            enabled = AgentLoops.installed != null && AgentPrefs.on(ctx),
            knowsApp = { name -> name.isNotBlank() && Apps.find(ctx, name) != null }
        )
        if (gate is AgentGate.Decision.Goal) runGoal(text, gate)?.let { return done(it, text) }

        // 2. Three things in one breath: three steps, in his order.
        if (Egyptian.isMulti(text, knows)) return done(runPlan(text, knows), text)

        // 3. Everything the command layer already understood, untouched.
        val one = dispatchOne(text)
        if (one.ok) return done(one, text)

        // 4. The wider reading: more phrasings, half sentences, the same request five ways.
        if (whole.known) return done(perform(whole), text)

        // 5. A command it can see the shape of but not the middle: one clear question.
        Egyptian.guess(text)?.let { question ->
            return CommandResult(true, "محتاج أعرف", question, Amber)
        }
        return one
    }

    /**
     * A finished answer is remembered as the last thing he asked, so «كررها» repeats it and a
     * correction has something to correct. A repeat itself is not remembered, or «كرر» would
     * only ever repeat «كرر».
     */
    private fun done(result: CommandResult, text: String): CommandResult {
        if (result.ok) runCatching { store.rememberCommand(text) }
        return result
    }

    /** «كررها»: the last thing he asked, exactly as it was, run again. */
    private fun repeatLast(): CommandResult {
        val last = store.lastCommand()
        if (last.isNullOrBlank()) {
            return CommandResult(true, "محتاج أعرف", "أكرر إيه؟ لسه مفيش أمر اتنفّذ.", Amber)
        }
        val r = run(last)
        return CommandResult(
            r.ok, "تم التنفيذ • نفس اللي قبل كده", r.detail, r.color, r.undo
        )
    }

    /**
     * «لأ مش كده، قصدي بكرة»: the correction is the new command. If he only fixed the end of it,
     * the verb from the command he is correcting is put back in front, and the sentence that
     * finally worked is saved so the same correction is never needed twice.
     */
    private fun handleCorrection(rest: String): CommandResult {
        val fixed = rest.trim()
        val last = store.lastCommand()
        if (fixed.isBlank() && last.isNullOrBlank()) {
            return CommandResult(true, "محتاج أعرف", "أصحّح إيه؟ قول الأمر الصح من الأول.", Amber)
        }
        val startsVerb = fixed.isNotBlank() && Egyptian.isVerb(
            Egyptian.foldWord(fixed.split(Regex("\\s+")).first())
        )
        val sentence = when {
            fixed.isBlank() -> return CommandResult(true, "محتاج أعرف", "أعمل إيه بدلها؟", Amber)
            startsVerb -> fixed
            last.isNullOrBlank() -> fixed
            else -> last.trim().split(Regex("\\s+")).first() + " " + fixed
        }
        if (Egyptian.parse(sentence).kind == Egyptian.Kind.CORRECTION) {
            return CommandResult(true, "محتاج أعرف", "مش فاهم التصحيح. قول الأمر الصح كامل.", Amber)
        }
        val r = run(sentence)
        if (r.ok) {
            Synonyms.save(ctx, sentence, Egyptian.parse(sentence))
            runCatching { store.rememberCommand(sentence) }
        }
        return CommandResult(r.ok, if (r.ok) "اتصلّح • ${r.title}" else r.title, r.detail, r.color, r.undo)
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
        Egyptian.Kind.TIMER_CANCEL -> stopTimers()
        Egyptian.Kind.TIMER_RESUME -> resumeTimer()
        Egyptian.Kind.LOG_LAST -> lastActions()
        Egyptian.Kind.TIMER_LEFT -> timeLeft()
        Egyptian.Kind.REMIND -> addReminder(step.original)
        Egyptian.Kind.EXPENSE -> addExpense(step.original)
        Egyptian.Kind.INCOME -> addIncomeNow(step.original)
        Egyptian.Kind.DEBT -> addDebt(step.original)
        Egyptian.Kind.SPEND -> spendSoFar(step.target)
        Egyptian.Kind.MY_MONEY -> spendSoFar(step.target.ifBlank { "الكل" })
        Egyptian.Kind.MY_TASKS -> myTasks()
        Egyptian.Kind.DONE_TASK -> finishTask(step.target)
        Egyptian.Kind.REPEAT -> repeatLast()
        Egyptian.Kind.CORRECTION -> handleCorrection(step.target)
        Egyptian.Kind.TIME_NOW -> clockNow()
        Egyptian.Kind.VOLUME_UP -> CommandResult(true, "تم التنفيذ • الصوت", Device.louder(ctx), Gold)
        Egyptian.Kind.VOLUME_DOWN -> CommandResult(true, "تم التنفيذ • الصوت", Device.softer(ctx), Gold)
        Egyptian.Kind.MUTE -> CommandResult(true, "تم التنفيذ • الصوت", Device.mute(ctx), Gold)
        Egyptian.Kind.MUSIC -> CommandResult(true, "تم التنفيذ • الموسيقى", Device.media(ctx, step.target), Gold)
        Egyptian.Kind.PREFERENCE -> rememberPreference(step.target.ifBlank { step.original })
        Egyptian.Kind.SEND -> prepareMessage(step.target, step.extra)
        Egyptian.Kind.CONFIRM -> sendPending()
        Egyptian.Kind.NOTIFY_ALOUD_ON -> notifyAloud(true)
        Egyptian.Kind.NOTIFY_ALOUD_OFF -> notifyAloud(false)
        Egyptian.Kind.COPY -> copyToClipboard(step.original)
        Egyptian.Kind.PASTE -> pasteFromClipboard()
        Egyptian.Kind.HOME -> onScreen("الرئيسية") { NabdAccessibility.homeBlocking() }
        Egyptian.Kind.RECENTS -> onScreen("التطبيقات الأخيرة") { NabdAccessibility.recentsBlocking() }
        Egyptian.Kind.SHADE -> onScreen("لوحة الإشعارات") { NabdAccessibility.shadeBlocking() }
        Egyptian.Kind.FLASHLIGHT ->
            CommandResult(true, "تم التنفيذ • الكشاف", Device.torch(ctx, step.target == "on"), Gold)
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
            .sortedByDescending { AppUse.count(ctx, it.pkg) }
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
        runCatching { AppUse.hit(ctx, app.pkg) }
        // «افتح X ودوس على Y»: the wait that makes the second step land on the app, not on
        // whatever was on the screen before it.
        if (NabdAccessibility.connected()) {
            runCatching { NabdAccessibility.waitForPackage(app.pkg, 2_500) }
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
            runCatching { NabdAccessibility.waitForPackage(app.pkg, 2_500) }
            val (tok, msg) = NabdAccessibility.tapBlocking(wanted)
            if (tok) return CommandResult(true, "تم التنفيذ • شاشة", "فتحت ${app.label} ودوست على «$wanted»", Success)
            // The app does not publish a screen by that name: look for it the way he would,
            // with the magnifier and the words, and only then say it is not there.
            val (found, how) = runCatching { NabdAccessibility.searchBlocking(wanted, 7_000) }
                .getOrDefault(false to msg)
            if (found) return CommandResult(true, "تم التنفيذ • بحث", how, Success)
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

    /**
     * «ايه اللي حصل؟»: the last few things it did, from the log it keeps on the phone. When
     * something goes wrong he can hear it instead of opening developer options.
     */
    private fun lastActions(): CommandResult {
        val lines = NabdLog.actions(ctx).take(3)
        if (lines.isEmpty()) return CommandResult(true, "تم التنفيذ • السجل", "مفيش حاجة مسجلة لسه", Amber)
        return CommandResult(true, "تم التنفيذ • السجل", lines.joinToString("\n"), Gold)
    }

    /** «وقف المؤقت»: the one on show goes; the others keep running. */
    private fun stopTimers(): CommandResult {
        timer.refreshNow()
        val shown = timer.timers.firstOrNull { it.running } ?: timer.timers.firstOrNull()
            ?: return CommandResult(true, "تم التنفيذ • مؤقت", "مفيش مؤقت شغال", Amber)
        timer.cancel(shown.id)
        return CommandResult(true, "تم التنفيذ • مؤقت", "وقفت ${shown.label}", Success)
    }

    /** «كمّل التايمر»: the paused one carries on. */
    private fun resumeTimer(): CommandResult {
        val resumed = timer.resumeShown()
            ?: return CommandResult(true, "تم التنفيذ • مؤقت", "مفيش مؤقت واقف أكملّه", Amber)
        return CommandResult(true, "تم التنفيذ • مؤقت", "كمّلت ${resumed.label}", Success)
    }

    /** «فاضل كام على المؤقت»: the countdown itself, named, for every timer running. */
    private fun timeLeft(): CommandResult {
        timer.refreshNow()
        val all = timer.timers
        if (all.isEmpty()) return CommandResult(true, "تم التنفيذ • مؤقت", "مفيش مؤقت شغال", Amber)
        val said = all.joinToString("، ") { t ->
            val m = t.remaining / 60
            val sec = t.remaining % 60
            val rest = if (m > 0) "$m دقيقة" + (if (sec > 0) " و$sec ثانية" else "") else "$sec ثانية"
            "${t.label}: فاضل $rest" + (if (t.paused) " (واقف)" else "")
        }
        return CommandResult(true, "تم التنفيذ • مؤقت", said, Gold)
    }

    private fun addReminder(text: String): CommandResult {
        val at = parseWhen(text)
            ?: return CommandResult(
                true, "محتاج أعرف",
                "أفكّرك امتى؟ قول «بكرة الساعة 9» أو «بعد ساعة».", Amber
            )
        val title = cleanReminderTitle(text)
        if (title.isBlank()) {
            return CommandResult(
                true, "محتاج أعرف",
                "أفكّرك بإيه؟ قول «فكرني بكرة الساعة 9 أجيب دوا».", Amber
            )
        }
        val twin = store.rems.firstOrNull {
            Apps.squash(it.title) == Apps.squash(title) && kotlin.math.abs(it.at - at) < 60_000L
        }
        if (twin != null) {
            return CommandResult(true, "تم التنفيذ • تذكير", "التذكير ده موجود أصلاً — ${twin.timeLabel}", Amber)
        }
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
        val title = text.replace(Regex("ضيف مهمة|ضيفلي|ضيف|مهمة|مهمه|عاجل|ضروري|لازم"), " ")
            .replace(Regex("\\s+"), " ").trim()
        if (title.isBlank()) {
            return CommandResult(true, "محتاج أعرف", "المهمة إيه؟ قول «ضيف مهمة مراجعة».", Amber)
        }
        val high = Regex("عاجل|ضروري").containsMatchIn(text)
        val id = store.addTask(title, high)
        return CommandResult(true, "تم التنفيذ • مهمة", "مهمة: $title", Gold, undo = {
            store.delete("task", id)
        })
    }

    /**
     * A permission this app cannot show a dialog for from a service: it opens the app, and the
     * app asks the moment it resumes (its own hook looks for a call in the log). Saying no is a
     * normal answer - the number is still there to be said out loud.
     */
    private fun askForPermission(what: String, name: String): CommandResult {
        PermAsk.need(ctx, PermAsk.CONTACTS)
        val i = Intent(ctx, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        runCatching { ctx.startActivity(i) }
        return CommandResult(
            true, "محتاج إذن",
            "محتاج إذن $what عشان ألاقي رقم «$name». فتحتلك التطبيق - وافق على الإذن وأنا أتصل.",
            Amber
        )
    }

    private fun placeCall(text: String): CommandResult {
        val phone = Regex("(\\+?\\d[\\d ]{6,})").find(text)?.groupValues?.get(1)?.replace(" ", "")
        if (phone != null) {
            val (ok, said) = Device.callNow(ctx, phone)
            return CommandResult(ok, if (ok) "تم التنفيذ • اتصال" else "مقدرتش أتصل", said, if (ok) Success else Danger)
        }
        // A name, not a number: it is looked up, and if there is any doubt it asks rather than
        // ringing the first person whose name happens to contain what he said.
        val name = text.replace(Regex("اتصل|اتصلي|كلم|كلمي|رن|اتصال|اكلم|بـ|على|علي|ب"), " ")
            .replace(Regex("\\s+"), " ").trim()
        if (name.isBlank()) {
            return CommandResult(true, "محتاج أعرف", "أكلّم مين؟ قول «اتصل بـ ماما» أو الرقم.", Amber)
        }
        if (!Device.canReadContacts(ctx)) return askForPermission("جهات الاتصال", name)
        val number = runCatching { Device.numberFor(ctx, name) }.getOrNull()
        if (number == null) {
            return CommandResult(
                true, "محتاج أعرف",
                "مش لاقي «$name» في جهات الاتصال. قول الرقم نفسه وأنا أتصل.",
                Amber
            )
        }
        val (ok, said) = Device.callNow(ctx, number)
        return CommandResult(ok, if (ok) "تم التنفيذ • اتصال" else "مقدرتش أتصل", said, if (ok) Success else Danger)
    }

    /**
     * «ابعت واتساب لروري إني جاي»: it works out who and what, then stops and asks. Nothing is
     * sent in his name until he says yes, and even then the last press is his.
     */
    private fun prepareMessage(contact: String, message: String): CommandResult {
        if (!whatsAppHere()) {
            return CommandResult(false, "مقدرتش أفتح", "واتساب مش متثبت على الجهاز، فمش هينفع أجهّز رسالة.", Danger)
        }
        if (contact.isBlank()) {
            return CommandResult(true, "محتاج أعرف", "أبعت لمين؟ قول «ابعت واتساب لروري إني جاي».", Amber)
        }
        if (message.isBlank()) {
            return CommandResult(true, "محتاج أعرف", "أقول له إيه؟ قول الرسالة بعد الاسم.", Amber)
        }
        if (!Device.canReadContacts(ctx)) return askForPermission("جهات الاتصال", contact)
        val number = runCatching { Device.numberFor(ctx, contact) }.getOrNull()
        if (number == null) {
            return CommandResult(
                true, "محتاج أعرف",
                "مش لاقي «$contact» في جهات الاتصال. قول الرقم وأنا أجهّز الرسالة.",
                Amber
            )
        }
        Pending.save(ctx, number, contact, message)
        return CommandResult(
            true, "محتاج تأكيد",
            "هجهّز رسالة لـ$contact: «$message». أأكد؟", Amber
        )
    }

    /** The yes. Then the chat opens with the words already in it, and he presses send. */
    private fun sendPending(): CommandResult {
        val pending = Pending.take(ctx)
            ?: return CommandResult(true, "محتاج أعرف", "مفيش رسالة مستنية تأكيد.", Amber)
        val (number, contact, message) = pending
        val ok = openWhatsApp(number, message)
        return if (ok) {
            CommandResult(
                true, "تم التنفيذ • واتساب",
                "فتحت واتساب لـ$contact والرسالة مكتوبة. دوس إرسال.", Success
            )
        } else {
            CommandResult(false, "مقدرتش أفتح", "واتساب مش متثبت على الجهاز", Danger)
        }
    }

    private fun copyToClipboard(text: String): CommandResult {
        val body = text.replace(Regex("انسخ|كوبي|copy"), " ").replace(Regex("\\s+"), " ").trim()
        if (body.isBlank()) return CommandResult(true, "محتاج أعرف", "أنسخ إيه؟", Amber)
        return CommandResult(true, "تم التنفيذ • نسخ", Device.copy(ctx, body), Success)
    }

    private fun pasteFromClipboard(): CommandResult {
        if (!NabdAccessibility.connected()) return controlOff()
        val (ok, msg) = NabdAccessibility.pasteBlocking()
        return CommandResult(ok, if (ok) "تم التنفيذ • لصق" else "مقدرتش ألصق", msg, if (ok) Success else Danger)
    }

    private fun openWhatsAppNow(text: String): CommandResult {
        val number = Regex("(\\+?\\d[\\d ]{6,})").find(text)?.groupValues?.get(1)?.replace(" ", "")
        return if (openWhatsApp(number)) {
            CommandResult(true, "تم التنفيذ • واتساب", "فتحت واتساب", Success)
        } else {
            CommandResult(false, "مقدرتش أفتح", "واتساب مش متثبت على الجهاز", Danger)
        }
    }

    /**
     * «خلي ردودك قصيرة» و«من دلوقتي الصوت واطي»: said once, kept, and sent to the model with
     * every call so he never has to say it again.
     */
    private fun rememberPreference(text: String): CommandResult {
        val said = text.replace(Regex("خليك|خلي|من دلوقتي|من دلوقت|دايماً|دايما"), " ")
            .replace(Regex("\\s+"), " ").trim()
        if (said.isBlank()) return CommandResult(true, "محتاج أعرف", "أفتكر إيه عنك؟", Amber)
        val key = "pref_" + Apps.squash(said).take(40)
        Tone.remember(ctx, key, said)
        return CommandResult(true, "تم التنفيذ • فاكرها", "تمام، هفتكر إنك عايز «$said»", Success)
    }

    private fun clockNow(): CommandResult = CommandResult(true, "نَبْض", Gemini.clock(), GoldLight)

    /** Money in: its own row, and the balance moves the right way. */
    private fun addIncomeNow(text: String): CommandResult {
        val amount = parseAmount(text)
            ?: return CommandResult(true, "محتاج أعرف", "قبضت كام؟ قول مثلاً: قبضت 5000 مرتب.", Amber)
        val note = text.replace(Regex("قبضت|كسبت|استلمت|دخلني|مرتب|المرتب|راتب|جنيه|ج\\.م|\\d+"), " ")
            .replace(Regex("\\s+"), " ").trim().ifEmpty { "دخل" }
        val id = store.addIncome(amount, note, "دخل")
        return CommandResult(true, "تم التنفيذ • دخل", "دخل $amount ج.م — $note", Success, undo = {
            store.delete("tx", id)
        })
    }

    /** What he owes or is owed: a task with the number in it, so it shows up until it is settled. */
    private fun addDebt(text: String): CommandResult {
        val amount = parseAmount(text)
        val who = text.replace(Regex("استلفت|سلفت|مديون|عليا|لي|عند|دين|قرض|فلوس|جنيه|\\d+"), " ")
            .replace(Regex("\\s+"), " ").trim()
        val mine = Regex("لي عند|عندي لي|مستحق لي").containsMatchIn(text)
        val title = when {
            amount != null && who.isNotBlank() && mine -> "لي عند $who: $amount ج.م"
            amount != null && who.isNotBlank() -> "عليا لـ $who: $amount ج.م"
            amount != null -> "دين: $amount ج.م"
            else -> text.trim()
        }
        val id = store.addTask(title, false)
        return CommandResult(true, "تم التنفيذ • دين", title, Amber, undo = {
            store.delete("task", id)
        })
    }

    /** «صرفت كام النهاردة؟»: the rows themselves, not an estimate. */
    private fun spendSoFar(whenPart: String): CommandResult {
        val cal = Calendar.getInstance()
        val from = when (whenPart) {
            "اليوم" -> {
                cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0)
                cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
                cal.timeInMillis
            }
            "الشهر" -> {
                cal.set(Calendar.DAY_OF_MONTH, 1)
                cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0)
                cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
                cal.timeInMillis
            }
            else -> 0L
        }
        val spent = store.spentSince(from)
        val label = when (whenPart) {
            "اليوم" -> "النهاردة"
            "الشهر" -> "الشهر ده"
            else -> "من الأول خالص"
        }
        val income = store.income
        val tail = if (income > 0) "، والمتبقي معاك ${store.balance} ج.م" else ""
        return CommandResult(true, "تم التنفيذ • مصاريف", "صرفت $label: $spent ج.م$tail", Gold)
    }

    private fun myTasks(): CommandResult {
        val open = store.tasks.filter { !it.done }
        if (open.isEmpty()) return CommandResult(true, "تم التنفيذ • مهام", "مفيش مهام مفتوحة", Success)
        val said = open.take(5).joinToString("، ") { (if (it.high) "• " else "") + it.title }
        return CommandResult(true, "تم التنفيذ • مهام", "عندك ${open.size} مهمة: $said", Gold)
    }

    /** «خلصت مهمة كذا»: the same tick he would press on the home screen. */
    private fun finishTask(spoken: String): CommandResult {
        val hit = store.completeTask(spoken)
            ?: return CommandResult(
                true, "محتاج أعرف",
                "مش لاقي مهمة اسمها «$spoken». عندك: " +
                    (store.tasks.filter { !it.done }.take(3).joinToString("، ") { it.title }.ifEmpty { "مفيش مهام" }),
                Amber
            )
        return CommandResult(true, "تم التنفيذ • مهمة", "خلصت: ${hit.title}", Success, undo = {
            store.toggleTask(hit.id)
        })
    }

    // ---- the phone's own state -------------------------------------------

    /**
     * The switch for reading notifications out loud. On: the orb says the new ones while it is
     * running. Off, which is the default and what it starts as: nothing is read at all.
     */
    private fun notifyAloud(on: Boolean): CommandResult {
        if (on && !NabdNotifications.enabled(ctx)) {
            return CommandResult(
                false, "محتاج إذن الإشعارات",
                "دوس على «إشعارات الفون» في الرئيسية وشغّله مرة واحدة، وبعدها أقدر أقرا الجديد بصوت.",
                Danger
            )
        }
        NabdNotifications.setAloud(ctx, on)
        return if (on) {
            CommandResult(
                true, "تم التنفيذ • إشعارات",
                "تمام. هقرا الإشعارات الجديدة بصوت وأنا شغال بس — مش والتطبيق مقفول.", Success
            )
        } else {
            CommandResult(true, "تم التنفيذ • إشعارات", "تمام، مش هقراها لوحدي تاني.", Success)
        }
    }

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
        if (text.contains("نص ساعة") || text.contains("نص ساعه")) return 30 * 60
        if (text.contains("ربع ساعة") || text.contains("ربع ساعه")) return 15 * 60
        // «ساعة ونص» 90، «ساعة وربع» 75، «ساعة إلا ربع» 45: the hour and the bit he adds to it.
        if (text.contains("ساعة") || text.contains("ساعه")) {
            if (Regex("الا ربع|إلا ربع").containsMatchIn(text)) return 45 * 60
            if (Regex("ونص|و نص").containsMatchIn(text)) return 90 * 60
            if (Regex("وربع|و ربع").containsMatchIn(text)) return 75 * 60
            if (!Regex("\\d").containsMatchIn(text)) return 60 * 60
        }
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

    /**
     * When he means, or null when he did not say. A reminder he did not put a time on is a
     * question, not nine in the morning: guessing the hour is how a reminder becomes noise.
     */
    private fun parseWhen(text: String): Long? {
        val now = System.currentTimeMillis()
        val cal = Calendar.getInstance()
        cal.timeInMillis = now
        val folded = Apps.norm(text)

        // «بعد ساعة» و«بعد ربع ساعة»: a length of time from now, not a clock reading.
        if (folded.contains("بعد") && !folded.contains("بعد بكره")) {
            val minutes = parseDuration(text)?.let { it / 60 }
            if (minutes != null && minutes > 0) return now + minutes * 60_000L
        }

        val clock = hourAndMinute(text)
        val dayOffset = when {
            folded.contains("بعد بكره") -> 2
            folded.contains("بكره") -> 1
            folded.contains("النهارده") || folded.contains("اليوم") -> 0
            else -> 0
        }
        val weekday = WEEKDAYS.entries.firstOrNull { folded.contains(it.key) }?.value ?: -1
        val monthEnd = folded.contains("اخر الشهر") || folded.contains("نهايه الشهر")
        val nextWeek = folded.contains("الاسبوع الجاي") || folded.contains("الاسبوع القادم") ||
            folded.contains("اسبوع الجاي")

        // A day with no time is still a question, and so is a time with no day only when
        // nothing else was said at all.
        val hour = clock ?: return null

        if (weekday >= 0) {
            cal.add(Calendar.DAY_OF_YEAR, dayOffset)
            var guard = 0
            while (cal.get(Calendar.DAY_OF_WEEK) != weekday && guard < 8) {
                cal.add(Calendar.DAY_OF_YEAR, 1)
                guard++
            }
            cal.set(Calendar.HOUR_OF_DAY, hour.first)
            cal.set(Calendar.MINUTE, hour.second)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            if (cal.timeInMillis <= now) cal.add(Calendar.DAY_OF_YEAR, 7)
            return cal.timeInMillis
        }
        if (monthEnd) {
            cal.set(Calendar.DAY_OF_MONTH, cal.getActualMaximum(Calendar.DAY_OF_MONTH))
            cal.set(Calendar.HOUR_OF_DAY, hour.first)
            cal.set(Calendar.MINUTE, hour.second)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            if (cal.timeInMillis <= now) {
                cal.add(Calendar.MONTH, 1)
                cal.set(Calendar.DAY_OF_MONTH, cal.getActualMaximum(Calendar.DAY_OF_MONTH))
            }
            return cal.timeInMillis
        }
        if (nextWeek) cal.add(Calendar.DAY_OF_YEAR, 7)
        cal.add(Calendar.DAY_OF_YEAR, dayOffset)
        cal.set(Calendar.HOUR_OF_DAY, hour.first)
        cal.set(Calendar.MINUTE, hour.second)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        if (dayOffset == 0 && !nextWeek && cal.timeInMillis <= now) cal.add(Calendar.DAY_OF_YEAR, 1)
        return cal.timeInMillis
    }

    /** The hour and the minute he said, or null when he did not say one. */
    /** The clock reading, in the parser where it can be tested: null is «he did not say a time». */
    private fun hourAndMinute(text: String): Pair<Int, Int>? = Egyptian.clockTime(text)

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

    /** In the parser, where it can be tested: empty means «he only said a time». */
    private fun cleanReminderTitle(text: String): String = Egyptian.reminderSubject(text)

    // ---- device actions --------------------------------------------------

    private fun call(number: String) {
        val i = Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { ctx.startActivity(i) }
    }

    /** WhatsApp itself, not a browser that happens to answer the link. */
    private fun whatsAppHere(): Boolean = runCatching {
        ctx.packageManager.getLaunchIntentForPackage("com.whatsapp") != null ||
            runCatching { ctx.packageManager.getPackageInfo("com.whatsapp", 0) }.isSuccess
    }.getOrDefault(false)

    private fun openWhatsApp(number: String?, text: String? = null): Boolean {
        if (!whatsAppHere()) return false
        var url = if (number != null) "https://wa.me/$number" else "https://wa.me/"
        if (!text.isNullOrBlank()) {
            url += "?text=" + runCatching { java.net.URLEncoder.encode(text, "UTF-8") }.getOrDefault("")
        }
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return runCatching { ctx.startActivity(i) }.isSuccess
    }
}
