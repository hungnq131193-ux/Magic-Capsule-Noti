package com.horigin.app.sources

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.os.Build
import android.os.Process
import android.util.TypedValue
import com.horigin.app.core.DebugLog

/**
 * Which app (and which screen of it) is in front, from the system's usage events. Needs the user to
 * allow "Usage access" for this app in Settings (optional). Only the package and screen class names
 * of the front app are kept, in RAM; nothing about what the user does in it is read or stored.
 */
object ForegroundApp {
    data class Front(val pkg: String, val cls: String?)

    /** How far back to look the first time (the front app may have been opened long ago). */
    private const val FIRST_LOOKBACK_MS = 6 * 60 * 60 * 1000L

    @Volatile
    private var last: Front? = null

    @Volatile
    private var queriedUntil = 0L

    private val themeCache = HashMap<String, Boolean?>()

    fun hasAccess(context: Context): Boolean = try {
        val ops = context.getSystemService(AppOpsManager::class.java)
        when (ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)) {
            AppOpsManager.MODE_ALLOWED -> true
            // Some ROMs leave the op at "default", which then means: decided by the permission.
            AppOpsManager.MODE_DEFAULT ->
                context.checkSelfPermission(android.Manifest.permission.PACKAGE_USAGE_STATS) ==
                    PackageManager.PERMISSION_GRANTED
            else -> false
        }
    } catch (e: RuntimeException) {
        false
    }

    /** App in front, or null when unknown (no access, or nothing seen yet). */
    fun current(context: Context): Front? {
        if (!hasAccess(context)) {
            clear()
            return null
        }
        try {
            val now = System.currentTimeMillis()
            val from = if (queriedUntil == 0L) now - FIRST_LOOKBACK_MS else queriedUntil - 2_000L
            val events = context.getSystemService(UsageStatsManager::class.java).queryEvents(from, now)
            val event = UsageEvents.Event()
            while (events != null && events.hasNextEvent()) {
                events.getNextEvent(event)
                if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED) {
                    last = Front(event.packageName, event.className)
                }
            }
            queriedUntil = now
        } catch (e: RuntimeException) {
            // Keep the last known value.
        }
        return last
    }

    fun clear() {
        last = null
        queriedUntil = 0L
    }

    /** The launcher (home screen) package. */
    fun homePackage(context: Context): String? = try {
        context.packageManager.resolveActivity(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            PackageManager.MATCH_DEFAULT_ONLY,
        )?.activityInfo?.packageName
    } catch (e: RuntimeException) {
        null
    }

    fun clearThemeCache() {
        synchronized(themeCache) { themeCache.clear() }
    }

    /**
     * Whether the top of [front] is light, read from that screen's own theme as it resolves with
     * the current light/dark mode: its "light status bar" flag, else its status bar colour, else its
     * window background colour. Null when the theme says nothing usable.
     */
    fun lightTop(context: Context, front: Front): Boolean? {
        val night = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        val key = "${front.pkg}/${front.cls}/$night"
        synchronized(themeCache) { if (themeCache.containsKey(key)) return themeCache[key] }
        val result = try {
            resolve(context, front)
        } catch (e: Exception) {
            DebugLog.log("Background", "theme of front app unreadable: ${e.javaClass.simpleName}")
            null
        }
        synchronized(themeCache) { themeCache[key] = result }
        return result
    }

    private fun resolve(context: Context, front: Front): Boolean? {
        val pm = context.packageManager
        val app = pm.getApplicationInfo(front.pkg, 0)
        val activityTheme = front.cls?.let {
            try {
                pm.getActivityInfo(ComponentName(front.pkg, it), 0).themeResource
            } catch (e: PackageManager.NameNotFoundException) {
                0
            }
        } ?: 0
        val theme = activityTheme.takeIf { it != 0 } ?: app.theme
        if (theme == 0) return null
        val ctx = context.createPackageContext(front.pkg, 0)
        ctx.setTheme(theme)
        val tv = TypedValue()
        val t = ctx.theme
        fun colourOf(attr: Int): Int? {
            if (!t.resolveAttribute(attr, tv, true)) return null
            return if (tv.type >= TypedValue.TYPE_FIRST_COLOR_INT && tv.type <= TypedValue.TYPE_LAST_COLOR_INT) tv.data else null
        }
        // An opaque status bar colour is what is really behind the island, except for apps drawn
        // edge to edge (Android 15+ ignores the colour for apps built for it).
        val edgeToEdge = Build.VERSION.SDK_INT >= 35 && app.targetSdkVersion >= 35
        val bar = if (edgeToEdge) null else colourOf(android.R.attr.statusBarColor)
        if (bar != null && Color.alpha(bar) > 200) return Color.luminance(bar) > 0.5f
        // "Light status bar" set to true is a clear sign. False says little: every base theme
        // defines it as false, so apps that never set it would all look dark.
        val lightBar = t.resolveAttribute(android.R.attr.windowLightStatusBar, tv, true) &&
            tv.type == TypedValue.TYPE_INT_BOOLEAN && tv.data != 0
        val bg = colourOf(android.R.attr.colorBackground) ?: colourOf(android.R.attr.windowBackground)
        val bgLight = bg?.takeIf { Color.alpha(it) > 200 }?.let { Color.luminance(it) > 0.5f }
        DebugLog.log("Background", "theme ${front.pkg}: bar=${bar?.let { Integer.toHexString(it) }} lightBar=$lightBar bgLight=$bgLight")
        if (lightBar) return true
        if (bgLight != null) return bgLight
        return null
    }
}
