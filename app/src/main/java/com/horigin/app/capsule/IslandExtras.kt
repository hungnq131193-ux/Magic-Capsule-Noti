package com.horigin.app.capsule

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import com.horigin.app.R
import com.horigin.app.core.AppSettings
import com.horigin.app.core.DebugLog
import com.horigin.app.ui.MainActivity
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Things the user puts on the capsule: a pinned note and a timer. Both survive a restart (settings). */
object IslandExtras {
    private const val TIMER_CHANNEL = "timer_done"
    private const val TIMER_DONE_ID = 0x54494D45
    private const val MAX_PIN_CHARS = 200

    fun pin(context: Context, raw: String) {
        val text = raw.replace(Regex("\\s+"), " ").trim().take(MAX_PIN_CHARS)
        if (text.isEmpty()) return
        AppSettings.edit { copy(pinnedNote = text) }
        showPin(context, text)
    }

    fun unpin(context: Context) {
        AppSettings.edit { copy(pinnedNote = "") }
        CapsuleMirror.clearStatus(context, CapsuleMirror.PIN_KEY)
    }

    private fun showPin(context: Context, text: String) {
        CapsuleMirror.showStatus(context, CapsuleMirror.PIN_KEY, "📌", text, "", text, revive = true)
    }

    fun startTimer(context: Context, minutes: Int, label: String) {
        val end = System.currentTimeMillis() + minutes * 60_000L
        val name = label.trim().ifEmpty { context.getString(R.string.timer_default) }
        AppSettings.edit { copy(timerEndMs = end, timerLabel = name) }
        schedule(context, end)
        showTimer(context, end, name)
    }

    fun cancelTimer(context: Context) {
        AppSettings.edit { copy(timerEndMs = 0L, timerLabel = "") }
        context.getSystemService(AlarmManager::class.java).cancel(donePending(context))
        CapsuleMirror.clearStatus(context, CapsuleMirror.TIMER_KEY)
    }

    private fun showTimer(context: Context, end: Long, name: String) {
        val at = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(end))
        CapsuleMirror.showStatus(
            context, CapsuleMirror.TIMER_KEY, "⏳", name, context.getString(R.string.timer_running, name, at),
            chip = null, countdownTo = end, endAtMs = end + 60_000L, timer = true, revive = true,
        )
    }

    /** Puts the pin and a running timer (plus its exact alarm) back after the app was restarted or rebooted. */
    fun restore(context: Context) {
        val s = AppSettings.state.value
        if (s.pinnedNote.isNotEmpty()) CapsuleMirror.showStatus(context, CapsuleMirror.PIN_KEY, "📌", s.pinnedNote, "", s.pinnedNote)
        val now = System.currentTimeMillis()
        if (s.timerEndMs > now) {
            schedule(context, s.timerEndMs)
            showTimer(context, s.timerEndMs, s.timerLabel)
        } else if (s.timerEndMs > 0L) {
            // It ended while the phone was off or the app was being updated: say so late rather than never.
            timerDone(context)
        }
    }

    private fun schedule(context: Context, end: Long) {
        val am = context.getSystemService(AlarmManager::class.java)
        val pi = donePending(context)
        try {
            am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, end, pi)
        } catch (e: SecurityException) {
            // ponytail: no exact-alarm grant → may ring up to a few minutes late; USE_EXACT_ALARM normally covers it.
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, end, pi)
        }
    }

    private fun donePending(context: Context): PendingIntent = PendingIntent.getBroadcast(
        context, TIMER_DONE_ID, Intent(context, TimerDoneReceiver::class.java),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** The timer's own alert: a sound and a banner, the one place this app alerts by itself. */
    fun timerDone(context: Context) {
        // Already told by [restore], which can run just before the alarm arrives.
        if (AppSettings.state.value.timerEndMs == 0L) return
        val name = AppSettings.state.value.timerLabel.ifEmpty { context.getString(R.string.timer_default) }
        AppSettings.edit { copy(timerEndMs = 0L, timerLabel = "") }
        CapsuleMirror.clearStatus(context, CapsuleMirror.TIMER_KEY)
        val nm = context.getSystemService(NotificationManager::class.java)
        val sound = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION)
        nm.createNotificationChannel(
            NotificationChannel(TIMER_CHANNEL, context.getString(R.string.timer_channel), NotificationManager.IMPORTANCE_HIGH).apply {
                setSound(sound, AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build())
                enableVibration(true)
            },
        )
        val open = PendingIntent.getActivity(
            context, TIMER_DONE_ID, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val n = Notification.Builder(context, TIMER_CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_island)
            .setContentTitle(context.getString(R.string.timer_done, name))
            .setContentText(context.getString(R.string.timer_done_text))
            .setCategory(Notification.CATEGORY_ALARM)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .build()
        try {
            nm.notify(TIMER_DONE_ID, n)
        } catch (e: RuntimeException) {
            DebugLog.log("Timer", "notify failed ${e.javaClass.simpleName}")
        }
    }
}

class TimerDoneReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        AppSettings.init(context.applicationContext)
        val pending = goAsync()
        CoroutineScope(Dispatchers.Main).launch {
            try {
                AppSettings.awaitLoaded()
                IslandExtras.timerDone(context.applicationContext)
            } finally {
                pending.finish()
            }
        }
    }
}
