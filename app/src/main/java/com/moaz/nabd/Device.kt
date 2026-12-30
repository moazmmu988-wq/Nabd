package com.moaz.nabd

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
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
}
