package com.horigin.app.sources

import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.telecom.TelecomManager
import com.horigin.app.core.DebugLog

/**
 * Remembers which app and notification channel the last call notification came from (names only,
 * no call data), so the user can be taken straight to that channel to switch off the system's own
 * pop-up / full-screen incoming call window and keep only the island.
 */
object CallChannel {
    private const val PREFS = "call_channel"

    fun remember(context: Context, pkg: String, channel: String?) {
        if (channel.isNullOrEmpty()) return
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (p.getString("pkg", null) == pkg && p.getString("channel", null) == channel) return
        p.edit().putString("pkg", pkg).putString("channel", channel).apply()
        DebugLog.log("Call", "call channel remembered: $pkg/$channel")
    }

    /** Opens the call channel's settings, else the dialer's notification settings. */
    fun openSettings(context: Context) {
        val p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val dialer = try {
            context.getSystemService(TelecomManager::class.java)?.defaultDialerPackage
        } catch (e: Exception) {
            null
        }
        val pkg = p.getString("pkg", null)
        val channel = p.getString("channel", null)
        val candidates = buildList {
            if (pkg != null && channel != null) {
                add(
                    Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
                        .putExtra(Settings.EXTRA_CHANNEL_ID, channel),
                )
            }
            for (app in listOfNotNull(pkg, dialer).distinct()) {
                add(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, app))
            }
            add(Intent("android.settings.NOTIFICATION_SETTINGS"))
        }
        for (intent in candidates) {
            try {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (e: Exception) {
                DebugLog.log("Call", "settings intent failed: ${e.javaClass.simpleName}")
            }
        }
    }
}
