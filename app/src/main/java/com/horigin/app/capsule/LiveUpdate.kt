package com.horigin.app.capsule

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.provider.Settings

/**
 * Android 16+ "Live Updates" (promoted ongoing notifications), the public way to get a status-bar
 * chip / Magic Capsule surface. Called by reflection so the app also runs on firmware where these
 * calls are missing.
 */
object LiveUpdate {
    /** Notification.EXTRA_REQUEST_PROMOTED_ONGOING. */
    private const val EXTRA_REQUEST_PROMOTED = "android.requestPromotedOngoing"

    /** Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS. */
    private const val ACTION_PROMOTION_SETTINGS = "android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS"

    fun supported(): Boolean = Build.VERSION.SDK_INT >= 36

    /** Asks the system to promote the notification and sets the short chip text. */
    fun request(builder: Notification.Builder, chipText: String?) {
        if (!supported()) return
        val viaMethod = try {
            Notification.Builder::class.java
                .getMethod("setRequestPromotedOngoing", Boolean::class.javaPrimitiveType)
                .invoke(builder, true)
            true
        } catch (e: Throwable) {
            false
        }
        if (!viaMethod) builder.addExtras(Bundle().apply { putBoolean(EXTRA_REQUEST_PROMOTED, true) })
        if (!chipText.isNullOrBlank()) {
            for (type in listOf(String::class.java, CharSequence::class.java)) {
                try {
                    Notification.Builder::class.java.getMethod("setShortCriticalText", type).invoke(builder, chipText)
                    break
                } catch (e: Throwable) {
                    // Try the next signature.
                }
            }
        }
    }

    /** Structural check before posting (`Notification.hasPromotableCharacteristics()`). */
    fun hasPromotableCharacteristics(n: Notification): Boolean? {
        if (!supported()) return null
        return try {
            Notification::class.java.getMethod("hasPromotableCharacteristics").invoke(n) as? Boolean
        } catch (e: Throwable) {
            null
        }
    }

    /** Null when the phone cannot tell (Android older than 16, or the call is missing). */
    fun canPost(context: Context): Boolean? {
        if (!supported()) return null
        return try {
            val nm = context.getSystemService(NotificationManager::class.java)
            NotificationManager::class.java.getMethod("canPostPromotedNotifications").invoke(nm) as? Boolean
        } catch (e: Throwable) {
            null
        }
    }

    /** True / false once posted: did the system actually promote it. Null when it cannot tell. */
    fun isPromoted(n: Notification): Boolean? {
        if (!supported()) return null
        return try {
            val flag = Notification::class.java.getField("FLAG_PROMOTED_ONGOING").getInt(null)
            (n.flags and flag) != 0
        } catch (e: Throwable) {
            null
        }
    }

    /** Opens this app's Live Updates switch, falling back to its notification settings. */
    fun openSettings(context: Context) {
        val candidates = listOf(
            Intent(ACTION_PROMOTION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
        )
        for (intent in candidates) {
            try {
                context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (e: Exception) {
                // Some firmware lacks the screen; try the next one.
            }
        }
    }
}
