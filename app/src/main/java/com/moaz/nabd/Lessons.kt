package com.moaz.nabd

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * What he taught it by hand: one command, and the place on the screen it should press for that
 * command. Saved on the phone, so the next time he says the same thing it just works.
 */
data class Lesson(
    val command: String,
    val pkg: String,
    val viewId: String,
    val text: String,
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val learnedAt: Long
)

object Lessons {
    private const val PREFS = "nabd_lessons"

    private fun key(command: String) = Apps.squash(command)

    fun save(ctx: Context, lesson: Lesson) {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val all = JSONObject(prefs.getString("all", "{}") ?: "{}")
        all.put(
            key(lesson.command),
            JSONObject().apply {
                put("command", lesson.command)
                put("pkg", lesson.pkg)
                put("viewId", lesson.viewId)
                put("text", lesson.text)
                put("left", lesson.left)
                put("top", lesson.top)
                put("right", lesson.right)
                put("bottom", lesson.bottom)
                put("at", lesson.learnedAt)
            }
        )
        prefs.edit().putString("all", all.toString()).apply()
    }

    fun get(ctx: Context, command: String): Lesson? {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val all = runCatching { JSONObject(prefs.getString("all", "{}") ?: "{}") }.getOrNull() ?: return null
        val o = all.optJSONObject(key(command)) ?: return null
        return Lesson(
            command = o.optString("command"),
            pkg = o.optString("pkg"),
            viewId = o.optString("viewId"),
            text = o.optString("text"),
            left = o.optInt("left"),
            top = o.optInt("top"),
            right = o.optInt("right"),
            bottom = o.optInt("bottom"),
            learnedAt = o.optLong("at")
        )
    }

    fun all(ctx: Context): List<Lesson> {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val o = runCatching { JSONObject(prefs.getString("all", "{}") ?: "{}") }.getOrNull() ?: return emptyList()
        val out = ArrayList<Lesson>()
        for (k in o.keys()) {
            o.optJSONObject(k)?.let { j ->
                out.add(
                    Lesson(
                        command = j.optString("command"),
                        pkg = j.optString("pkg"),
                        viewId = j.optString("viewId"),
                        text = j.optString("text"),
                        left = j.optInt("left"),
                        top = j.optInt("top"),
                        right = j.optInt("right"),
                        bottom = j.optInt("bottom"),
                        learnedAt = j.optLong("at")
                    )
                )
            }
        }
        return out.sortedByDescending { it.learnedAt }
    }

    fun forget(ctx: Context, command: String) {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val all = runCatching { JSONObject(prefs.getString("all", "{}") ?: "{}") }.getOrNull() ?: return
        all.remove(key(command))
        prefs.edit().putString("all", all.toString()).apply()
    }

    /** For the log and the answer: «لما تقولي كذا هدوس على كذا». */
    fun describe(l: Lesson): String {
        val where = if (l.viewId.isNotBlank()) l.viewId.substringAfterLast('/') else l.text.ifBlank { "المكان اللي دُست عليه" }
        return "«${l.command}» → $where"
    }

    fun asArray(ctx: Context): JSONArray {
        val a = JSONArray()
        all(ctx).forEach { l ->
            a.put(
                JSONObject().apply {
                    put("command", l.command)
                    put("viewId", l.viewId)
                    put("text", l.text)
                }
            )
        }
        return a
    }
}
