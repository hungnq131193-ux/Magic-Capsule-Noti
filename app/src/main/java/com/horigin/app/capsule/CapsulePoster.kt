package com.horigin.app.capsule

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import com.horigin.app.R
import com.horigin.app.core.SettingsData

/** Builds and posts the one notification that becomes the capsule. Holds no state; [CapsuleMirror] decides what is shown. */
internal object CapsulePoster {
    const val MODE_HONOR = 1
    const val MODE_LIVE = 2
    const val CAPSULE_NOTIFICATION_ID = 0x484F5247

    /**
     * New id on purpose: on the user's phone the old channel had been raised to IMPORTANCE_HIGH, so
     * every capsule also popped up as a banner (0.8.5-log1: `capsule_mirror:4`).
     */
    private const val CHANNEL_ID = "capsule_quiet"
    private val OLD_CHANNELS = listOf("capsule_mirror", "capsule_media_player", "island_service")
    private const val GROUP_KEY = "horigin.capsule.primary"

    /** Extra life of the system timeout, which only cleans up if this process dies. */
    private const val TIMEOUT_MARGIN_MS = 2_000L

    /** Posts or updates [item] in place; throws what the system throws. Returns what became of the HONOR data. */
    fun post(
        context: Context,
        item: CapsuleItem,
        s: SettingsData,
        holdMs: Long?,
        line: String?,
        frameIndex: Int,
        haloFraction: Float,
    ): HonorCapsule.Result? {
        val nm = context.getSystemService(NotificationManager::class.java)
        ensureChannel(context, nm)
        val nowMs = System.currentTimeMillis()
        val eta = item.etaAtMs.takeIf { it > nowMs }
        val useChrono = eta == null && item.hasChronometer && item.whenMs > 0L
        val effectiveWhen = eta ?: if (useChrono) item.whenMs else nowMs
        val mode = s.capsuleMode
        val dynamicChipIcon = if (s.capsuleRich) item.chipIconAt(frameIndex, haloFraction) else item.appLogo
        val hasProgressBar = item.progressMax > 0 || item.indeterminate
        val isDelivery = item.stamp == CapsuleLook.Stamp.DELIVERY

        fun buildCandidate(useCustomSmallIcon: Boolean, useProgressStyle: Boolean): Notification {
            val builder = Notification.Builder(context, CHANNEL_ID)
                .setContentTitle(item.title)
                .setContentText(item.text)
                .setSubText(item.app)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setLocalOnly(true)
                .setShowWhen(eta != null || useChrono)
                .setWhen(effectiveWhen)
                .setCategory(Notification.CATEGORY_STATUS)
                // Only the capsule, never our own banner: a child of a group whose summary does the
                // alerting is kept out of heads-up whatever importance the phone gives the channel.
                .setGroup(GROUP_KEY)
                .setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)
                .setContentIntent(tapIntent(context, item))
            // Compact row in the shade (user, 1.0.1): no large picture, no long text.
            if (s.capsuleRich) builder.setColor(item.accent)
            // On MagicOS / Android 17 Live Updates, smallIcon IS the left-side picture of the native capsule:
            // smart context stamp, pulsing voice ring, countdown halo logo, or live-event progress ring.
            val mono = item.monoIcon.takeIf { !HonorCapsule.available() && !s.capsuleRich }
            if (mono != null) {
                builder.setSmallIcon(Icon.createWithBitmap(mono))
            } else if (useCustomSmallIcon) {
                builder.setSmallIcon(Icon.createWithBitmap(dynamicChipIcon))
            } else {
                builder.setSmallIcon(R.drawable.ic_stat_island)
            }
            if (useChrono) {
                builder.setUsesChronometer(true)
                builder.setChronometerCountDown(item.countDown)
            }
            if (hasProgressBar) {
                val tracker = if (useProgressStyle && isDelivery && !item.indeterminate) {
                    CapsuleArt.progressTrackerBitmap(item.accent)
                } else {
                    null
                }
                val styled = useProgressStyle && s.capsuleRich && LiveUpdate.applyProgressStyle(
                    builder = builder,
                    progress = item.progress,
                    max = item.progressMax,
                    indeterminate = item.indeterminate,
                    accent = item.accent,
                    isDelivery = isDelivery,
                    trackerBitmap = tracker,
                )
                if (!styled) {
                    builder.setProgress(item.progressMax, item.progress, item.indeterminate)
                }
            }
            item.actions.forEach(builder::addAction)
            if (holdMs != null) {
                builder.setTimeoutAfter(holdMs + TIMEOUT_MARGIN_MS)
            } else if (item.endAtMs > nowMs) {
                // Cleans up even if MagicOS has frozen this app by the time the item ends.
                builder.setTimeoutAfter(item.endAtMs - nowMs)
            }
            // No short text: with a future `when` the system writes "4 phút" itself and counts down.
            val chip = if (eta != null) {
                null
            } else if (item.pinnedChip != null) {
                item.pinnedChip
            } else if (!line.isNullOrBlank()) {
                line
            } else {
                CapsulePolicy.chipText(
                    title = item.title,
                    progress = item.progress,
                    progressMax = item.progressMax,
                )
            }
            if (mode != MODE_HONOR) LiveUpdate.request(builder, chip)
            return builder.build()
        }

        var notification = buildCandidate(useCustomSmallIcon = true, useProgressStyle = hasProgressBar)
        if (mode != MODE_HONOR && LiveUpdate.supported() &&
            LiveUpdate.hasPromotableCharacteristics(notification) == false
        ) {
            if (hasProgressBar) {
                notification = buildCandidate(useCustomSmallIcon = true, useProgressStyle = false)
            }
            if (LiveUpdate.hasPromotableCharacteristics(notification) == false) {
                notification = buildCandidate(useCustomSmallIcon = false, useProgressStyle = false)
            }
        }

        val mainLine = line ?: CapsulePolicy.capsuleLine(
            app = item.app,
            title = item.title,
            text = item.text,
            progress = item.progress,
            progressMax = item.progressMax,
        )
        val rich = if (s.capsuleRich) {
            HonorCapsule.Rich(
                experimental = s.capsuleExperimental,
                background = CapsuleLook.tintedBlack(item.accent),
                clock = if (s.capsuleExperimental && useChrono) HonorCapsule.Clock(item.whenMs, item.countDown) else null,
            )
        } else {
            null
        }
        val honor = if (mode != MODE_LIVE) {
            HonorCapsule.attach(
                notification,
                appName = item.app.ifEmpty { item.title },
                mainText = if (rich?.clock != null) item.title else mainLine,
                subText = item.app,
                icon = dynamicChipIcon,
                color = if (s.capsuleRich) item.accent else BRAND_COLOR,
                holdMs = holdMs,
                rich = rich,
            )
        } else {
            null
        }
        // Always update in place: cancel + notify on the same ID can make SystemUI lose the new post.
        nm.notify(CAPSULE_NOTIFICATION_ID, notification)
        return honor
    }

    fun cancel(context: Context) =
        context.getSystemService(NotificationManager::class.java).cancel(CAPSULE_NOTIFICATION_ID)

    /** What the phone made of the capsule, for the status line in the settings. */
    fun describe(
        context: Context,
        mode: Int,
        honor: HonorCapsule.Result?,
    ): String {
        val nm = context.getSystemService(NotificationManager::class.java)
        val parts = ArrayList<String>()
        parts += when (honor) {
            null -> context.getString(R.string.capsule_diag_honor_off)
            HonorCapsule.Result.Attached -> context.getString(R.string.capsule_diag_honor_ok)
            HonorCapsule.Result.NotAvailable -> context.getString(R.string.capsule_diag_honor_missing)
            is HonorCapsule.Result.Failed -> context.getString(R.string.capsule_diag_honor_failed, honor.reason)
        }
        if (mode != MODE_HONOR) {
            val active = try {
                nm.activeNotifications.firstOrNull { it.id == CAPSULE_NOTIFICATION_ID }
            } catch (_: RuntimeException) {
                null
            }
            val promoted = active?.let { LiveUpdate.isPromoted(it.notification) }
            parts += when {
                !LiveUpdate.supported() -> context.getString(R.string.capsule_diag_live_old)
                LiveUpdate.canPost(context) == false -> context.getString(R.string.capsule_diag_live_blocked)
                promoted == true -> context.getString(R.string.capsule_diag_live_ok)
                promoted == false -> context.getString(R.string.capsule_diag_live_no)
                active == null -> context.getString(R.string.capsule_diag_gone)
                else -> context.getString(R.string.capsule_diag_live_unknown)
            }
        }
        return parts.joinToString("\n")
    }

    private fun ensureChannel(context: Context, nm: NotificationManager) {
        if (nm.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.capsule_channel),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
        OLD_CHANNELS.forEach(nm::deleteNotificationChannel)
    }

    /** Opens the notification's source app directly when the capsule is tapped. */
    private fun tapIntent(context: Context, item: CapsuleItem): PendingIntent = PendingIntent.getActivity(
        context,
        CAPSULE_NOTIFICATION_ID,
        openAppIntent(context, item.pkg, item.contentIntent),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun openAppIntent(context: Context, pkg: String, contentIntent: PendingIntent?): Intent =
        Intent(context, CapsuleOpenActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(CapsuleOpenActivity.EXTRA_PACKAGE, pkg)
            .putExtra(CapsuleOpenActivity.EXTRA_INTENT, contentIntent)

    fun honorTag(r: HonorCapsule.Result?): String = when (r) {
        null -> "off"
        HonorCapsule.Result.Attached -> "attached"
        HonorCapsule.Result.NotAvailable -> "missing"
        is HonorCapsule.Result.Failed -> "failed:${r.reason}"
    }
}
