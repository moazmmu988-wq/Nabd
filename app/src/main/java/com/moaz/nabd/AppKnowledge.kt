package com.moaz.nabd

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.drawable.BitmapDrawable

/**
 * What نَبْض knows about an app besides its name: its package, the screen it opens on, the
 * screens inside it, and its icon. And the one thing he actually wants from that knowledge:
 * «افتح الإعدادات على الواي فاي» should land on Wi-Fi, not on the top of Settings.
 *
 * Two ways in. Settings has a published action for almost every screen inside it, so those open
 * exactly. Every other app is asked for its own exported screens and matched by name.
 */
object AppKnowledge {

    data class Screen(val label: String, val component: String)

    private const val SETTINGS_PKG = "com.android.settings"

    private fun isSettings(pkg: String) = pkg == SETTINGS_PKG || pkg.contains("settings")

    /** Opens a screen inside Settings straight away. */
    fun openSettingsScreen(ctx: Context, spoken: String): String? {
        val hit = SettingsScreens.find(spoken) ?: return null
        val label = hit.label
        val action = hit.action
        val plain = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val ok = runCatching { ctx.startActivity(plain) }.isSuccess
        if (ok) return label
        // Some builds only resolve the action when it is aimed at Settings itself.
        val aimed = Intent(action).setPackage(SETTINGS_PKG).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return if (runCatching { ctx.startActivity(aimed) }.isSuccess) label else null
    }

    /**
     * The app's own screens that another app is allowed to open, named. Labels that are just the
     * app's own name are dropped: they say nothing about where they go.
     */
    fun screens(ctx: Context, app: Apps.App): List<Screen> {
        val pm = ctx.packageManager
        val info = runCatching { pm.getPackageInfo(app.pkg, PackageManager.GET_ACTIVITIES) }.getOrNull()
        val acts = info?.activities ?: return emptyList()
        val out = LinkedHashMap<String, Screen>()
        val appName = Apps.squash(app.label)
        for (a in acts) {
            val name = a.name ?: continue
            if (!a.exported) continue
            val comp = ComponentName(app.pkg, name)
            val label = runCatching {
                pm.getActivityInfo(comp, 0).loadLabel(pm).toString()
            }.getOrNull()?.trim().orEmpty()
            if (label.isBlank() || Apps.squash(label) == appName) continue
            out.putIfAbsent(comp.flattenToString(), Screen(label, comp.flattenToString()))
        }
        return out.values.toList()
    }

    /** The screen inside this app whose name matches what he said, if there is one. */
    fun findScreen(ctx: Context, app: Apps.App, spoken: String): Screen? {
        val want = Apps.squash(spoken)
        if (want.isEmpty()) return null
        val list = screens(ctx, app)
        list.firstOrNull { Apps.squash(it.label) == want }?.let { return it }
        list.firstOrNull { Apps.squash(it.label).startsWith(want) }?.let { return it }
        list.firstOrNull { Apps.squash(it.label).contains(want) }?.let { return it }
        // «wifisettings» and «settingsactivity» are how the screens are named inside the app.
        val flat = want.replace(" ", "")
        return list.firstOrNull { s ->
            val cls = s.component.substringAfterLast('/').lowercase()
            flat.length >= 4 && cls.contains(flat)
        }
    }

    /**
     * «افتح <تطبيق> على <حاجة>». Returns null when the app has no screen by that name, so the
     * caller can open the app and look for the words on the screen instead.
     */
    fun openScreen(ctx: Context, app: Apps.App, spoken: String): Screen? {
        if (isSettings(app.pkg)) {
            val label = openSettingsScreen(ctx, spoken)
            if (label != null) return Screen(label, SETTINGS_PKG)
        }
        val hit = findScreen(ctx, app, spoken) ?: return null
        val intent = Intent(Intent.ACTION_MAIN)
            .setComponent(ComponentName.unflattenFromString(hit.component))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return if (runCatching { ctx.startActivity(intent) }.isSuccess) hit else null
    }

    /** The app's icon, for the app list. */
    fun icon(ctx: Context, pkg: String): Bitmap? = runCatching {
        val d = ctx.packageManager.getApplicationIcon(pkg)
        if (d is BitmapDrawable && d.bitmap != null) return d.bitmap
        val w = d.intrinsicWidth.takeIf { it > 0 } ?: 96
        val h = d.intrinsicHeight.takeIf { it > 0 } ?: 96
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, w, h)
        d.draw(Canvas(bmp))
        bmp
    }.getOrNull()
}
