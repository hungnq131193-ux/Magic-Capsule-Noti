package com.horigin.app.sources

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Process

/**
 * Which app is in front, from the system's usage events. Needs the user to allow "Usage access"
 * for this app in Settings (optional). Only the package name of the front app is kept, in RAM;
 * nothing about what the user does in it is read or stored.
 */
object ForegroundApp {
    private const val WINDOW_MS = 30_000L

    @Volatile
    private var last: String? = null

    fun hasAccess(context: Context): Boolean = try {
        val ops = context.getSystemService(AppOpsManager::class.java)
        ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName) ==
            AppOpsManager.MODE_ALLOWED
    } catch (e: RuntimeException) {
        false
    }

    /** Package in front, or null when unknown (no access, or nothing seen yet). */
    fun current(context: Context): String? {
        if (!hasAccess(context)) {
            last = null
            return null
        }
        try {
            val now = System.currentTimeMillis()
            val events = context.getSystemService(UsageStatsManager::class.java).queryEvents(now - WINDOW_MS, now)
            val event = UsageEvents.Event()
            while (events != null && events.hasNextEvent()) {
                events.getNextEvent(event)
                if (event.eventType == UsageEvents.Event.ACTIVITY_RESUMED) last = event.packageName
            }
        } catch (e: RuntimeException) {
            // Keep the last known value.
        }
        return last
    }

    fun clear() {
        last = null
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
}
