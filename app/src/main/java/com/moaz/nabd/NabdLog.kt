package com.moaz.nabd

import android.content.Context
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The last things that happened, kept on the phone so a wrong action can be traced without
 * asking him to dig through developer options. Nothing here leaves the device.
 */
object NabdLog {

    private const val PREFS = "nabd_log"
    private const val KEY = "lines"
    private const val MAX = 60
    private val fmt = SimpleDateFormat("dd/MM HH:mm:ss", Locale.US)

    fun record(ctx: Context, kind: String, text: String) {
        runCatching {
            val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            val arr = JSONArray(prefs.getString(KEY, "[]"))
            val line = fmt.format(Date()) + " · " + kind + " · " + text.take(300)
            val out = JSONArray()
            out.put(line)
            for (i in 0 until minOf(arr.length(), MAX - 1)) out.put(arr.getString(i))
            prefs.edit().putString(KEY, out.toString()).apply()
        }
    }

    fun recent(ctx: Context): List<String> = runCatching {
        val arr = JSONArray(ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "[]"))
        (0 until arr.length()).map { arr.getString(it) }
    }.getOrDefault(emptyList())

    /**
     * The orb is always listening and always blinking, and its own chatter used to fill the
     * three lines «آخر الحركات» shows. Those lines are not actions; these kinds are.
     */
    private val NOISE = setOf("دايرة", "ميكروفون", "مؤشر", "صوت", "استثناء", "سمع")

    fun actions(ctx: Context): List<String> = recent(ctx).filter { line ->
        line.split(" · ", limit = 3).getOrNull(1).orEmpty() !in NOISE
    }

    fun clear(ctx: Context) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, "[]").apply()
    }

    fun all(ctx: Context): String = recent(ctx).joinToString("\n")
}
