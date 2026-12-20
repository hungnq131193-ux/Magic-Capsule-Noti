package com.horigin.app.core

import android.app.ActivityManager
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.horigin.app.capsule.LiveUpdate

/** Measurements for the log of the test build. Never logs notification content. */
object Diag {
    // ponytail: a 2 s tick is only for the test build; remove it once the delay is explained.
    private const val TICK_MS = 2_000L
    private const val LATE_MS = 1_500L
    private val main = Handler(Looper.getMainLooper())
    /** A stop this long makes a capsule visibly late (0.8.5-log1: up to 217 s). */
    private const val WORRY_MS = 3_000L
    private const val DAY_MS = 24 * 3_600_000L
    private var dueAt = 0L
    private var app: Context? = null
    private val tick = object : Runnable {
        override fun run() {
            val late = SystemClock.elapsedRealtime() - dueAt
            if (late > LATE_MS) DebugLog.log("Freeze", "app was stopped or stuck for ${late}ms")
            if (late > WORRY_MS) app?.let { noteFreeze(it, late) }
            schedule()
        }

        fun schedule() {
            dueAt = SystemClock.elapsedRealtime() + TICK_MS
            main.postDelayed(this, TICK_MS)
        }
    }

    /** Runs only while the screen is on, where a frozen app means a late capsule. */
    fun watchFreezes(context: Context, on: Boolean) {
        app = context.applicationContext
        main.removeCallbacks(tick)
        if (on) tick.schedule()
    }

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

    /** Count and worst length of the stops in the last day, for the warning on Home. */
    fun freezes(context: Context): Pair<Int, Long> {
        val p = prefs(context)
        if (System.currentTimeMillis() - p.getLong("freeze_since", 0L) >= DAY_MS) return 0 to 0L
        return p.getInt("freeze_count", 0) to p.getLong("freeze_worst", 0L)
    }

    /** The user says the launch settings are changed: count again from zero. */
    fun resetFreezes(context: Context) {
        prefs(context).edit().clear().apply()
        DebugLog.log("USER", "app launch settings changed, freeze count reset")
    }

    /** Short stable id that links the log lines of one notification. */
    fun id(key: String): String = Integer.toHexString(key.hashCode())

    fun screen(context: Context): String =
        "screenOn=${context.getSystemService(PowerManager::class.java).isInteractive} " +
            "locked=${context.getSystemService(KeyguardManager::class.java).isKeyguardLocked}"

    fun posted(context: Context, sbn: StatusBarNotification, map: NotificationListenerService.RankingMap?) {
        val n = sbn.notification ?: return
        val own = sbn.packageName == context.packageName
        val r = NotificationListenerService.Ranking()
        val ranked = map?.getRanking(sbn.key, r) == true
        DebugLog.log(
            if (own) "Echo" else "Recv",
            "${id(sbn.key)} ${if (own) "id=${sbn.id}" else sbn.packageName} late=${System.currentTimeMillis() - sbn.postTime}ms " +
                "cat=${n.category} style=${style(n)} flags=0x${Integer.toHexString(n.flags)} fsi=${n.fullScreenIntent != null} " +
                (if (ranked) "imp=${r.importance} dndPass=${r.matchesInterruptionFilter()} " else "") +
                (if (own) "promoted=${LiveUpdate.isPromoted(n)} vendor=${vendorKeys(n)} " else "") + screen(context),
        )
    }

    fun style(n: Notification): String =
        n.extras.getString(Notification.EXTRA_TEMPLATE)?.substringAfterLast('$')?.substringAfterLast('.') ?: "-"

    /** Names (not values) of extras that only HONOR's own system uses. */
    fun vendorKeys(n: Notification): List<String> = try {
        n.extras.keySet().filter { key -> VENDOR.any { key.contains(it, ignoreCase = true) } }.sorted()
    } catch (_: RuntimeException) {
        emptyList()
    }

    private val VENDOR = listOf("honor", "huawei", "hn_", "hw_", "capsule", "island")

    fun state(context: Context) {
        val s = AppSettings.state.value
        DebugLog.log(
            "State",
            "enabled=${s.capsuleEnabled} short=${s.capsuleShortEnabled} ongoing=${s.capsuleOngoingEnabled} " +
                "music=${s.capsuleMusicEnabled} allApps=${s.capsuleAllApps} chosen=${s.capsuleApps.size} " +
                "blocked=${s.capsuleBlockedApps.size} mode=${s.capsuleMode} secs=${s.capsuleSeconds} rich=${s.capsuleRich} " +
                "subtitles=${s.capsuleSubtitles} experimental=${s.capsuleExperimental} hideText=${s.capsuleHideText}",
        )
        val nm = context.getSystemService(NotificationManager::class.java)
        val me = ActivityManager.RunningAppProcessInfo().also { ActivityManager.getMyMemoryState(it) }
        DebugLog.log(
            "State",
            "notifAccess=${PermissionChecker.hasNotificationAccess(context)} canPost=${nm.areNotificationsEnabled()} " +
                "livePermitted=${LiveUpdate.canPost(context)} batteryUnlimited=${PermissionChecker.ignoresBatteryOptimizations(context)} " +
                "powerSave=${context.getSystemService(PowerManager::class.java).isPowerSaveMode} dnd=${nm.currentInterruptionFilter} " +
                "processImportance=${me.importance} channels=" +
                nm.notificationChannels.joinToString { "${it.id}:${it.importance}" } + " " + screen(context),
        )
        DebugLog.log("State", "soundPlaying=${context.getSystemService(AudioManager::class.java).isMusicActive}")
    }
}
