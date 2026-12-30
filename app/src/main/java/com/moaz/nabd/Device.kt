package com.moaz.nabd

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.view.KeyEvent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.provider.Settings

/**
 * The phone's own state, in words he can use: the battery, the connection, the volume. Read from
 * the system's own sources, never guessed, and said the way he asks.
 */
object Device {

    fun battery(ctx: Context): String {
        val bm = ctx.getSystemService(BatteryManager::class.java)
        val level = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1
        if (level < 0) return "مش عارف أقرا البطارية"
        val charging = runCatching {
            val i = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val status = i?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
            status == BatteryManager.BATTERY_STATUS_CHARGING || status == BatteryManager.BATTERY_STATUS_FULL
        }.getOrDefault(false)
        return when {
            level >= 100 -> "البطارية مليانة 100%"
            charging -> "البطارية $level% وبتشحن"
            level <= 15 -> "البطارية $level% — واطية، اشحنها"
            else -> "البطارية $level%"
        }
    }

    fun net(ctx: Context): String {
        val cm = ctx.getSystemService(ConnectivityManager::class.java) ?: return "مش عارف أقرا الشبكة"
        val n = cm.activeNetwork
        val caps = n?.let { cm.getNetworkCapabilities(it) }
        val airplane = runCatching {
            Settings.Global.getInt(ctx.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) == 1
        }.getOrDefault(false)
        if (airplane) return "الطيران شغال، فمفيش نت"
        return when {
            caps == null -> "مفيش نت خالص"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "الواي فاي متوصل"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "بيانات الموبايل شغالة"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "متوصل بكابل"
            else -> "فيه نت بس مش عارف نوعه"
        }
    }

    fun volume(ctx: Context): String {
        val am = ctx.getSystemService(AudioManager::class.java) ?: return "مش عارف أقرا الصوت"
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val now = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        val pct = (now * 100) / max
        return when {
            now == 0 -> "الصوت مكتوم"
            pct >= 100 -> "الصوت على الآخر 100%"
            else -> "الصوت على $pct%"
        }
    }

    /** Everything at once, for «إيه حالة الفون». */
    fun state(ctx: Context): String = battery(ctx) + "، " + net(ctx) + "، " + volume(ctx)

    // ---- calling, and the clipboard ----

    /**
     * The number of the person he named, when the app is allowed to read contacts. Null when it
     * is not allowed, or when nothing matches: the caller asks «مين؟» instead of dialling the
     * first thing that looks close.
     */
    /** Reading contacts needs his permission; asking the provider without it is a denial in the log. */
    fun canReadContacts(ctx: Context): Boolean = runCatching {
        ctx.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    fun canPlaceCalls(ctx: Context): Boolean = runCatching {
        ctx.checkSelfPermission(android.Manifest.permission.CALL_PHONE) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
    }.getOrDefault(false)

    fun numberFor(ctx: Context, name: String): String? {
        if (!canReadContacts(ctx)) return null
        val want = Apps.norm(name)
        if (want.isBlank()) return null
        return runCatching {
            val uri = android.provider.ContactsContract.CommonDataKinds.Phone.CONTENT_URI
            val cols = arrayOf(
                android.provider.ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME,
                android.provider.ContactsContract.CommonDataKinds.Phone.NUMBER
            )
            ctx.contentResolver.query(uri, cols, null, null, null)?.use { cur ->
                var best: String? = null
                var bestScore = 0
                while (cur.moveToNext()) {
                    val n = Apps.norm(cur.getString(0).orEmpty())
                    if (n.isBlank()) continue
                    val score = when {
                        n == want -> 100
                        n.startsWith(want) -> 70
                        n.contains(want) -> 50
                        else -> 0
                    }
                    if (score > bestScore) {
                        bestScore = score
                        best = cur.getString(1)
                    }
                }
                best
            }
        }.getOrNull()
    }

    /** Dials straight away when the phone lets it, and says so plainly when it does not. */
    fun callNow(ctx: Context, number: String): Pair<Boolean, String> {
        val clean = number.replace(" ", "")
        val direct = Intent(Intent.ACTION_CALL, android.net.Uri.parse("tel:" + clean))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (runCatching { ctx.startActivity(direct) }.isSuccess) {
            return true to "بتصل بـ " + clean
        }
        val dial = Intent(Intent.ACTION_DIAL, android.net.Uri.parse("tel:" + clean))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return if (runCatching { ctx.startActivity(dial) }.isSuccess) {
            true to "فتحت الاتصال بـ " + clean + " — محتاج إذن الاتصال عشان أتصل لوحدي"
        } else {
            false to "مش قادر أفتح الاتصال"
        }
    }

    fun copy(ctx: Context, text: String): String {
        val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
            ?: return "مفيش حافظة على الجهاز"
        return runCatching {
            cm.setPrimaryClip(android.content.ClipData.newPlainText("نبض", text))
            "نسخت «" + text + "»"
        }.getOrElse { "مقدرتش أنسخ" }
    }

    // ---- the switches he asks for by voice ----

    private fun music(ctx: Context): AudioManager? = ctx.getSystemService(AudioManager::class.java)

    /** One press of the volume key, in software: the phone's own step, not a number I made up. */
    private fun stepVolume(ctx: Context, up: Boolean): String {
        val am = music(ctx) ?: return "مش عارف أوصل للصوت"
        val dir = if (up) AudioManager.ADJUST_RAISE else AudioManager.ADJUST_LOWER
        runCatching { am.adjustStreamVolume(AudioManager.STREAM_MUSIC, dir, AudioManager.FLAG_SHOW_UI) }
        return volume(ctx)
    }

    fun louder(ctx: Context): String = stepVolume(ctx, true)
    fun softer(ctx: Context): String = stepVolume(ctx, false)

    fun mute(ctx: Context): String {
        val am = music(ctx) ?: return "مش عارف أوصل للصوت"
        val ok = runCatching {
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, AudioManager.FLAG_SHOW_UI)
        }.isSuccess
        return if (ok) "كتمت الصوت" else "مقدرتش أكتم الصوت"
    }

    /** Play, pause, next, previous: the same keys the headset sends. */
    fun media(ctx: Context, what: String): String {
        val am = music(ctx) ?: return "مش عارف أوصل للموسيقى"
        val key = when (what) {
            "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
            "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
            "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
            else -> KeyEvent.KEYCODE_MEDIA_PLAY
        }
        val sent = runCatching {
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
            am.dispatchMediaKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
        }.isSuccess
        val said = when (what) {
            "pause" -> "وقفت الموسيقى"
            "next" -> "اللي بعدها"
            "previous" -> "اللي قبلها"
            else -> "شغلت الموسيقى"
        }
        return if (sent) said else "مقدرتش أوصل للموسيقى"
    }

    /** The flashlight, through the camera service the system already runs. */
    fun torch(ctx: Context, on: Boolean): String {
        val cm = ctx.getSystemService(CameraManager::class.java) ?: return "مفيش كشاف على الجهاز"
        val id = runCatching { cm.cameraIdList.firstOrNull { it.isNotEmpty() } }.getOrNull()
            ?: return "مفيش كاميرا أفتح منها الكشاف"
        return runCatching {
            cm.setTorchMode(id, on)
            if (on) "شغلت الكشاف" else "قفلت الكشاف"
        }.getOrElse { "مقدرتش أفتح الكشاف" }
    }

}

/**
 * An إذن asked for at the moment he asks for the thing, and never on a guess. The command writes
 * down which permission it needs and opens the app; the app asks once and takes the note away.
 *
 * This replaced a check that ran on every resume and matched «كلم» inside «والكلام ده كله»: the
 * dialog turned up five minutes after a run, unasked, and hid the orb.
 */
object PermAsk {
    private const val PREFS = "nabd_perm"
    private const val KEY = "ask"

    const val CONTACTS = android.Manifest.permission.READ_CONTACTS
    const val PHONE = android.Manifest.permission.CALL_PHONE

    /** The command side: this is what it needs, waiting for the app to come to the front. */
    fun need(ctx: Context, perm: String) {
        runCatching {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, perm).apply()
        }
    }

    /** The app side, on resume: the one permission to ask for, taken away so it is asked once. */
    fun take(ctx: Context): String? {
        val prefs = runCatching { ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }.getOrNull()
            ?: return null
        val perm = prefs.getString(KEY, null) ?: return null
        prefs.edit().remove(KEY).apply()
        return perm
    }
}
