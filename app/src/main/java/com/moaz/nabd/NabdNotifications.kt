package com.moaz.nabd

import android.app.Notification
import android.content.Context
import android.content.Intent
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/**
 * His notifications, read through the one door Android gives an app for that. He turns it on
 * himself, once, and the app says plainly when it is not on instead of answering nothing.
 */
class NabdNotifications : NotificationListenerService() {

    override fun onListenerConnected() {
        live = this
        runCatching { NabdLog.record(this, "إشعارات", "الوصول للإشعارات اتوصل") }
    }

    /**
     * Every notification that arrives while the listener is connected is kept, newest last, so
     * the orb can say it out loud - but only if he turned that on. Nothing is kept beyond the
     * last few, and nothing is written to disk.
     */
    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        val n = sbn ?: return
        if (n.packageName == packageName) return
        val e = n.notification.extras
        val title = e.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (e.getCharSequence(Notification.EXTRA_TEXT)
            ?: e.getCharSequence(Notification.EXTRA_BIG_TEXT))?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return
        // A group summary repeats what its children already said.
        if ((n.notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        synchronized(fresh) {
            if (fresh.any { it.key == n.key }) return
            fresh.add(Item(appLabel(this, n.packageName), title, text, n.key, n.packageName))
            while (fresh.size > MAX_FRESH) fresh.removeAt(0)
        }
    }

    override fun onListenerDisconnected() {
        if (live === this) live = null
    }

    override fun onDestroy() {
        if (live === this) live = null
        super.onDestroy()
    }

    data class Item(val app: String, val title: String, val text: String, val key: String, val pkg: String)

    companion object {
        @Volatile private var live: NabdNotifications? = null

        /** The switch he turns on. Off by default: nothing reads in the background. */
        const val ALOUD_KEY = "read_aloud"
        private const val MAX_FRESH = 8
        private val fresh = ArrayList<Item>()

        fun aloudOn(ctx: Context): Boolean = Tone.get(ctx, ALOUD_KEY) != null

        fun setAloud(ctx: Context, on: Boolean) {
            if (on) {
                Tone.remember(ctx, ALOUD_KEY, "معاذ طلب مني أقرا الإشعارات الجديدة بصوت وأنا شغال")
            } else {
                Tone.forget(ctx, ALOUD_KEY)
            }
        }

        /**
         * What arrived since the last call, and it is handed over once. Empty when the switch is
         * off, which is the default: an assistant that starts talking about his notifications
         * without being asked is not a feature.
         */
        fun takeNew(ctx: Context, limit: Int = 2): List<Item> {
            if (!aloudOn(ctx) || live == null) return emptyList()
            synchronized(fresh) {
                if (fresh.isEmpty()) return emptyList()
                val out = fresh.take(limit)
                repeat(out.size) { if (fresh.isNotEmpty()) fresh.removeAt(0) }
                return out
            }
        }

        /** For the switch itself: is there anything waiting to be said right now. */
        fun waiting(): Int = synchronized(fresh) { fresh.size }

        fun connected(): Boolean = live != null

        /** The system's own list of who may read notifications: his phone's answer, not ours. */
        fun enabled(ctx: Context): Boolean {
            val flat = runCatching {
                android.provider.Settings.Secure.getString(
                    ctx.contentResolver, "enabled_notification_listeners"
                )
            }.getOrNull().orEmpty()
            return flat.contains(ctx.packageName)
        }

        /**
         * The page that switches *this app's* notification access on. The general notification
         * settings page has no such switch, which is why pressing the button used to look like
         * it did nothing.
         */
        fun openSettings(ctx: Context) {
            val component = android.content.ComponentName(ctx, NabdNotifications::class.java)
            // 1. Straight to our own row, on the Android versions that have a detail page.
            val detail = Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(
                    android.provider.Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME,
                    component.flattenToString()
                )
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { ctx.startActivity(detail) }.isSuccess) return
            // 2. The list of apps that may read notifications.
            val list = Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { ctx.startActivity(list) }.isSuccess) return
            // 3. Only then the general page, and say plainly that it is the wrong one.
            runCatching {
                ctx.startActivity(
                    Intent(android.provider.Settings.ACTION_SETTINGS)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            }
        }

        /** The notifications that are on the screen right now, newest first. */
        fun list(ctx: Context): List<Item> {
            val s = live ?: return emptyList()
            val raw = runCatching { s.activeNotifications }.getOrDefault(emptyArray())
            return raw.filter { it.packageName != s.packageName }
                .sortedByDescending { it.postTime }
                .map { snb ->
                    val e = snb.notification.extras
                    val title = e.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
                    val text = (e.getCharSequence(Notification.EXTRA_TEXT)
                        ?: e.getCharSequence(Notification.EXTRA_BIG_TEXT))?.toString().orEmpty()
                    Item(appLabel(ctx, snb.packageName), title, text, snb.key, snb.packageName)
                }
                .filter { it.title.isNotBlank() || it.text.isNotBlank() }
        }

        private fun appLabel(ctx: Context, pkg: String): String = runCatching {
            val pm = ctx.packageManager
            pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString()
        }.getOrDefault(pkg)

        /** «اقفل الإشعارات»: the ones that are showing go away. */
        fun clearAll(): Boolean {
            val s = live ?: return false
            return runCatching { s.cancelAllNotifications(); true }.getOrDefault(false)
        }

        fun dismiss(key: String): Boolean {
            val s = live ?: return false
            return runCatching { s.cancelNotification(key); true }.getOrDefault(false)
        }

        fun summary(items: List<Item>, limit: Int = 3): String {
            if (items.isEmpty()) return "مفيش إشعارات على الشاشة"
            val head = items.take(limit).joinToString("، ") { it ->
                val who = listOf(it.title, it.text).filter { t -> t.isNotBlank() }.joinToString(": ")
                if (who.isBlank()) it.app else it.app + " — " + who
            }
            val more = if (items.size > limit) " وكمان ${items.size - limit}" else ""
            return "عندك ${items.size} إشعار: $head$more"
        }
    }
}
