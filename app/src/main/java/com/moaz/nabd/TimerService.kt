package com.moaz.nabd

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.app.NotificationManager
import android.os.IBinder
import android.os.Looper

/**
 * Keeps the countdown alive when the app is not on screen: a foreground notification that ticks
 * once a second.
 *
 * It reads the timers through the same [TimerController] the screen uses. It used to read the
 * saved file itself, in a shape the app no longer wrote: it saw no total and no end, decided the
 * timer had finished the moment the app closed, said «المؤقت خلص» and erased the list. That is
 * why a running timer answered «مفيش مؤقت شغال» after a restart.
 */
class TimerService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var timer: TimerController? = null

    private val tick = object : Runnable {
        override fun run() {
            val t = timer ?: return
            t.tick()
            val shown = t.timers
            if (shown.isEmpty()) {
                stopSelf()
                return
            }
            // The nearest one, named: with three timers running the notification still has to
            // say which one is being counted.
            val near = shown.first()
            val mm = String.format(
                java.util.Locale.US, "%02d:%02d", near.remaining / 60, near.remaining % 60
            )
            val pct = if (near.total > 0) (near.remaining * 100 / near.total).coerceIn(0, 100) else 0
            val text = if (near.paused) "$mm — متوقف" else "$mm — $pct%"
            val nm = getSystemService(NotificationManager::class.java)
            nm?.notify(78, Notify.build(this@TimerService, near.label, text, ongoing = true))
            handler.postDelayed(this, 1000)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        timer = TimerController(applicationContext, Store(applicationContext))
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
