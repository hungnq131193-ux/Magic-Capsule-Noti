package com.horigin.app.core

import android.app.KeyguardManager
import android.app.Notification
import android.content.Context
import android.os.PowerManager
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import java.util.Collections

/**
 * Zero-timer freeze detector & lightweight diagnostics.
 * Instead of waking the main thread every 2 seconds, detects MagicOS iAware background freezes
 * passively whenever a fresh incoming notification arrives >3.5s after its `postTime`.
 */
object Diag {
    private const val WORRY_MS = 3_500L
    private const val MAX_PLAUSIBLE_DELAY_MS = 10 * 60_000L
    private const val DAY_MS = 24 * 3_600_000L

    private val seenKeys: MutableSet<String> = Collections.synchronizedSet(
        object : LinkedHashMap<String, Boolean>(128, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?): Boolean = size > 256
        }.let { Collections.newSetFromMap(it) },
    )

    private fun prefs(context: Context) = context.getSharedPreferences("diag", Context.MODE_PRIVATE)

    private fun noteFreeze(context: Context, ms: Long) {
        val p = prefs(context)
        val now = System.currentTimeMillis()
        val fresh = now - p.getLong("freeze_since", 0L) < DAY_MS
        p.edit()
            .putLong("freeze_since", if (fresh) p.getLong("freeze_since", now) else now)
            .putInt("freeze_count", if (fresh) p.getInt("freeze_count", 0) + 1 else 1)
            .putLong("freeze_worst", if (fresh) maxOf(ms, p.getLong("freeze_worst", 0L)) else ms)
            .apply()
    }

    /** Count and worst length of background delivery freezes in the last 24h, for Home warning. */
    fun freezes(context: Context): Pair<Int, Long> {
        val p = prefs(context)
        if (System.currentTimeMillis() - p.getLong("freeze_since", 0L) >= DAY_MS) return 0 to 0L
        return p.getInt("freeze_count", 0) to p.getLong("freeze_worst", 0L)
    }

    /** Resets the 24h freeze counter after the user adjusts MagicOS launch settings. */
    fun resetFreezes(context: Context) {
        prefs(context).edit().clear().apply()
    }

    fun id(key: String): String = Integer.toHexString(key.hashCode())

    fun screen(context: Context): String =
        "screenOn=${context.getSystemService(PowerManager::class.java).isInteractive} " +
            "locked=${context.getSystemService(KeyguardManager::class.java).isKeyguardLocked}"

    fun posted(context: Context, sbn: StatusBarNotification, @Suppress("UNUSED_PARAMETER") map: NotificationListenerService.RankingMap?) {
        if (sbn.packageName == context.packageName) return
        val isNewKey = seenKeys.add(sbn.key)
        if (isNewKey && !sbn.isOngoing) {
            val late = System.currentTimeMillis() - sbn.postTime
            if (late in WORRY_MS..MAX_PLAUSIBLE_DELAY_MS) {
                noteFreeze(context, late)
            }
        }
    }

    fun style(n: Notification): String =
        n.extras.getString(Notification.EXTRA_TEMPLATE)?.substringAfterLast('$')?.substringAfterLast('.') ?: "-"

    fun vendorKeys(n: Notification): List<String> = try {
        n.extras.keySet().filter { key -> VENDOR.any { key.contains(it, ignoreCase = true) } }.sorted()
    } catch (_: RuntimeException) {
        emptyList()
    }

    private val VENDOR = listOf("honor", "huawei", "hn_", "hw_", "capsule", "island")
}
