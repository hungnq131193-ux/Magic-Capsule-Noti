package com.horigin.app.capsule

import android.app.Notification
import android.app.PendingIntent
import android.graphics.Bitmap

internal const val BRAND_COLOR = 0xFF1F6FEB.toInt()

/** One event as the capsule and the drop card show it. */
internal class CapsuleItem(
    val key: String,
    val pkg: String,
    val app: String,
    val title: String,
    val text: String,
    val appLogo: Bitmap,
    val largeIcon: Bitmap,
    val contentIntent: PendingIntent?,
    val kind: CapsulePolicy.Kind,
    val progress: Int,
    val progressMax: Int,
    val indeterminate: Boolean,
    val hasChronometer: Boolean,
    val countDown: Boolean,
    val whenMs: Long,
    val couldPopBanner: Boolean,
    val channelId: String = "",
    val style: CapsuleLook.Style = CapsuleLook.Style.MESSAGE,
    val stamp: CapsuleLook.Stamp = CapsuleLook.Stamp.NONE,
    val combo: Int = 1,
    val accent: Int = BRAND_COLOR,
    /** Picture drawn for the new look: avatar with badge, progress ring or turn arrow. */
    val art: Bitmap = appLogo,
    val monoIcon: Bitmap? = null,
    /** Lines for the right side of the chip; empty = only the shortened title. */
    val chips: List<String> = emptyList(),
    val textHidden: Boolean = false,
    val postedAtMs: Long = System.currentTimeMillis(),
    /** Arrival time of a delivery or ride: the system counts down to it (`setWhen`); 0 = none. */
    val etaAtMs: Long = 0L,
    /** When this live item ends by itself (wall clock); 0 = when its source ends it. */
    val endAtMs: Long = 0L,
    /** Fixed text for the right side of the chip (weather, pin, OTP code, status). */
    val pinnedChip: String? = null,
    /** The source's own Reply / Mark-as-read buttons, fired with its own PendingIntents. */
    val actions: List<Notification.Action> = emptyList(),
    /** When the source posted it (wall clock); 0 = not from another app. */
    val sourcePostMs: Long = 0L,
    /** Picked for the drop card but not for the capsule, so it never falls back to the capsule. */
    val cardOnly: Boolean = false,
    /** Incoming ringing call (Messenger, Zalo, Truecaller, Phone) eligible for the glass banner. */
    val incomingCall: Boolean = false,
    val callAnswer: PendingIntent? = null,
    val callDecline: PendingIntent? = null,
) {
    /** A code or countdown whose time is up. */
    fun isOver(nowMs: Long): Boolean = endAtMs in 1..nowMs

    /** Dynamic left-slot artwork: smart stamp, pulsing voice ring, or brand countdown halo + shimmer. */
    fun chipIconAt(frameIndex: Int = 0, fractionLeft: Float = 1f): Bitmap {
        if (style != CapsuleLook.Style.MESSAGE) return art
        val shimmer = if (frameIndex in 0..2) frameIndex * 0.45f else -1f
        return when {
            stamp == CapsuleLook.Stamp.MONEY_IN && frameIndex == 0 ->
                CapsuleArt.moneyStamp(appLogo, inflow = true, fraction = fractionLeft)
            stamp == CapsuleLook.Stamp.MONEY_OUT && frameIndex == 0 ->
                CapsuleArt.moneyStamp(appLogo, inflow = false, fraction = fractionLeft)
            stamp == CapsuleLook.Stamp.VOICE ->
                CapsuleArt.voiceWaveIcon(appLogo, accent, step = frameIndex, fraction = fractionLeft)
            stamp == CapsuleLook.Stamp.DELIVERY && progressMax > 0 ->
                CapsuleArt.progressRing(appLogo, progress.toFloat() / progressMax, accent)
            else -> {
                val ringColor = if (stamp == CapsuleLook.Stamp.OTP) 0xFFFFD166.toInt() else accent
                CapsuleArt.countdownHaloIcon(appLogo, ringColor, fractionLeft, shimmer, combo)
            }
        }
    }
}
