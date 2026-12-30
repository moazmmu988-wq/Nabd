package com.moaz.nabd

import android.content.Context

/**
 * The switch for the agent loop, off until he turns it on.
 *
 * Off is the default because the loop plans its own steps: it is the one part of نَبْض whose next
 * action nobody wrote down. He turns it on when he wants it and it stays on until he says stop.
 */
object AgentPrefs {
    private const val PREFS = "nabd_agent"
    private const val ON = "loop_on"

    fun on(ctx: Context): Boolean = runCatching {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(ON, false)
    }.getOrDefault(false)

    fun set(ctx: Context, on: Boolean) {
        runCatching {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(ON, on).apply()
        }
    }
}

/**
 * [PhoneHandle] over the primitives the command layer already uses, so the loop and the router
 * touch the phone in exactly the same way: the same label search, the same wait, the same refusal
 * when the accessibility service is off, the same lines in the log.
 *
 * Everything here is blocking, because a loop is a sequence of "look, then act, then look again"
 * and each of those already has a blocking form with a timeout.
 */
class NabdPhone(private val ctx: Context) : PhoneHandle {

    override fun read(): String {
        if (!NabdAccessibility.connected()) return ""
        return runCatching {
            NabdAccessibility.readScreenBlocking().mapNotNull { it.text.ifBlank { it.desc } }
                .filter { it.isNotBlank() }.distinct().take(24).joinToString("\n")
        }.getOrDefault("")
    }

    override fun openApp(spoken: String): Boolean {
        val app = runCatching { Apps.find(ctx, spoken) }.getOrNull() ?: return false
        if (!runCatching { Apps.open(ctx, app) }.getOrDefault(false)) return false
        runCatching { AppUse.hit(ctx, app.pkg) }
        if (NabdAccessibility.connected()) runCatching { NabdAccessibility.waitForPackage(app.pkg, 2_500) }
        return true
    }

    override fun tap(label: String): Boolean {
        if (label.isBlank() || !NabdAccessibility.connected()) return false
        return runCatching { NabdAccessibility.tapBlocking(label).first }.getOrDefault(false)
    }

    override fun type(what: String, where: String): Boolean {
        if (what.isBlank() || !NabdAccessibility.connected()) return false
        return runCatching { NabdAccessibility.typeTextBlocking(where, what).first }.getOrDefault(false)
    }

    override fun scrollDown(): Boolean =
        runCatching { NabdAccessibility.scrollBlocking(true).first }.getOrDefault(false)

    override fun scrollUp(): Boolean =
        runCatching { NabdAccessibility.scrollBlocking(false).first }.getOrDefault(false)

    override fun back(): Boolean =
        runCatching { NabdAccessibility.backBlocking().first }.getOrDefault(false)

    override fun home(): Boolean =
        runCatching { NabdAccessibility.homeBlocking().first }.getOrDefault(false)

    override fun waitFor(label: String, ms: Long): Boolean {
        if (label.isBlank() || !NabdAccessibility.connected()) return false
        return runCatching { NabdAccessibility.waitForBlocking(label, ms).first }.getOrDefault(false)
    }
}
