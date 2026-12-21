package com.horigin.app.capsule

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.provider.Settings

/**
 * Android 16+ "Live Updates" (promoted ongoing notifications), the public way to get a status-bar
 * chip / Magic Capsule surface, plus native Android 16/17 `Notification.ProgressStyle` journey bars.
 * Called by reflection so the app compiles cleanly down to minSdk 30 and degrades safely on any ROM.
 */
object LiveUpdate {
    /** Notification.EXTRA_REQUEST_PROMOTED_ONGOING. */
    private const val EXTRA_REQUEST_PROMOTED = "android.requestPromotedOngoing"

    /** Settings.ACTION_APP_NOTIFICATION_PROMOTION_SETTINGS. */
    private const val ACTION_PROMOTION_SETTINGS = "android.settings.APP_NOTIFICATION_PROMOTION_SETTINGS"

    private const val CLS_PROGRESS_STYLE = "android.app.Notification\$ProgressStyle"
    private const val CLS_PROGRESS_SEGMENT = "android.app.Notification\$ProgressStyle\$Segment"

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

    /**
     * Attaches Android 16/17 native `Notification.ProgressStyle` (segmented journey bar + optional
     * moving tracker icon) to [builder] for delivery, ride, and download capsules.
     */
    fun applyProgressStyle(
        builder: Notification.Builder,
        progress: Int,
        max: Int,
        indeterminate: Boolean,
        accent: Int,
        isDelivery: Boolean,
        trackerBitmap: Bitmap?,
    ): Boolean {
        if (!supported() || (!indeterminate && max <= 0)) return false
        return try {
            val styleCls = Class.forName(CLS_PROGRESS_STYLE)
            val segCls = Class.forName(CLS_PROGRESS_SEGMENT)
            val intType = Int::class.javaPrimitiveType!!
            val boolType = Boolean::class.javaPrimitiveType!!
            val style = styleCls.getDeclaredConstructor().newInstance()

            runCatching { styleCls.getMethod("setStyledByProgress", boolType).invoke(style, true) }
            styleCls.getMethod("setProgressIndeterminate", boolType).invoke(style, indeterminate)

            if (!indeterminate && max > 0) {
                val addSeg = styleCls.getMethod("addProgressSegment", segCls)
                val segCtor = segCls.getConstructor(intType)
                val setColor = runCatching { segCls.getMethod("setColor", intType) }.getOrNull()
                if (isDelivery && max == 100) {
                    val dimColor = 0xFF394152.toInt()
                    for ((len, threshold) in listOf(35 to 1, 33 to 36, 32 to 69)) {
                        val seg = segCtor.newInstance(len)
                        setColor?.invoke(seg, if (progress >= threshold) accent else dimColor)
                        addSeg.invoke(style, seg)
                    }
                } else {
                    val seg = segCtor.newInstance(max)
                    setColor?.invoke(seg, accent)
                    addSeg.invoke(style, seg)
                }
                styleCls.getMethod("setProgress", intType).invoke(style, progress.coerceIn(0, max))
                if (trackerBitmap != null) {
                    runCatching {
                        styleCls.getMethod("setProgressTrackerIcon", Icon::class.java)
                            .invoke(style, Icon.createWithBitmap(trackerBitmap))
                    }
                }
            }
            builder.setStyle(style as Notification.Style)
            true
        } catch (_: Throwable) {
            false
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
