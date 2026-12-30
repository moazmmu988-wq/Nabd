package com.moaz.nabd

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.app.NotificationManager
import android.os.IBinder
import android.os.Looper
import org.json.JSONObject

/**
 * Keeps the countdown alive when the app is not on screen: a foreground notification that
 * ticks once a second, reading the persisted timer so a restart picks up where it left off.
 */
class TimerService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var store: Store? = null

    private val tick = object : Runnable {
        override fun run() {
            val s = store ?: return
            val saved = s.loadTimer()
            if (saved == null) {
                stopSelf()
                return
            }
            val total = saved.optInt("total", 1).coerceAtLeast(1)
            val paused = saved.optBoolean("paused")
            val endAt = saved.optLong("endAt")
            val remaining = if (paused) saved.optInt("remaining")
            else ((endAt - System.currentTimeMillis()) / 1000).toInt().coerceAtLeast(0)
            if (!paused && remaining <= 0) {
                val nm = getSystemService(NotificationManager::class.java)
                nm?.notify(77, Notify.build(this@TimerService, "نَبْض", saved.optString("label", "المؤقت") + " خلص"))
                s.saveTimer(null)
                stopSelf()
                return
            }
            val label = saved.optString("label", "مؤقت نَبْض")
            val mm = String.format(java.util.Locale.US, "%02d:%02d", remaining / 60, remaining % 60)
            val pct = (remaining * 100 / total).coerceIn(0, 100)
            val text = if (paused) "$mm — متوقف" else "$mm — $pct%"
            val nm = getSystemService(NotificationManager::class.java)
            nm?.notify(78, Notify.build(this@TimerService, label, text, ongoing = true))
            handler.postDelayed(this, 1000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        store = Store(applicationContext)
        Notify.ensure(this)
        val initial = Notify.build(this, "نَبْض", "المؤقت شغال", ongoing = true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(78, initial, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(78, initial)
        }
        handler.post(tick)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        handler.removeCallbacks(tick)
        handler.post(tick)
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        super.onDestroy()
    }

    companion object {
        fun start(ctx: Context) {
            val i = Intent(ctx, TimerService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) ctx.startForegroundService(i) else ctx.startService(i)
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, TimerService::class.java))
        }
    }
}
