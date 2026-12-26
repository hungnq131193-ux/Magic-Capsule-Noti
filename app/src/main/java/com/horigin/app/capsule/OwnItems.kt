package com.horigin.app.capsule

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import com.horigin.app.R
import com.horigin.app.core.SettingsData
import com.horigin.app.sources.FootballSource
import com.horigin.app.sources.PriceSource
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Events that come from this app itself: football, prices, status lines, the try-out samples and the summary after unlock. */
internal object OwnItems {
    private const val SAMPLE_REPLY_REQUEST = CapsulePoster.CAPSULE_NOTIFICATION_ID + 1
    private const val SAMPLE_CALL_REQUEST = CapsulePoster.CAPSULE_NOTIFICATION_ID + 3

    /** The score with the followed team first on the chip; the full line keeps home before away. */
    fun football(context: Context, m: FootballSource.Match, team: String, nowMs: Long): Ambient.Line {
        val (own, other) = if (m.away.id == team) m.away to m.home else m.home to m.away
        val kickOff = SimpleDateFormat("HH:mm", Locale.ROOT).format(Date(m.startMs))
        val started = m.state != "pre"
        val state = when {
            m.completed -> context.getString(R.string.football_over)
            !started -> context.getString(R.string.football_starts, kickOff)
            m.status == "STATUS_HALFTIME" -> context.getString(R.string.football_half)
            m.status == "STATUS_SHOOTOUT" -> context.getString(R.string.football_shootout)
            else -> m.clock
        }
        return Ambient.Line(
            emoji = "⚽",
            title = if (started) "${m.home.name} ${m.home.goals ?: 0}–${m.away.goals ?: 0} ${m.away.name}" else "${m.home.name} – ${m.away.name}",
            details = listOf(state, m.league).filter { it.isNotBlank() }.joinToString(" • "),
            chip = when {
                started -> "${own.abbr} ${own.goals ?: 0}-${other.goals ?: 0}"
                m.startMs > nowMs -> null
                else -> "${own.abbr}-${other.abbr}"
            },
            // Before the match the system counts down to the kick-off.
            countdownTo = if (!started && m.startMs > nowMs) m.startMs else 0L,
        )
    }

    fun gold(context: Context, g: PriceSource.Gold, seen: Long): Ambient.Line = Ambient.Line(
        emoji = "🥇",
        title = context.getString(R.string.gold_title, PriceSource.millions(g.sell)) + change(g.sell - seen, seen) { PriceSource.millions(it) },
        details = context.getString(R.string.gold_text, PriceSource.millions(g.buy), PriceSource.millions(g.sell)),
        chip = PriceSource.millions(g.sell),
    )

    fun fuel(context: Context, main: PriceSource.Fuel, all: List<PriceSource.Fuel>, zone: Int, seen: Int): Ambient.Line = Ambient.Line(
        emoji = "⛽",
        title = "${main.label}: ${PriceSource.dong(main.price(zone))}" +
            change((main.price(zone) - seen).toLong(), seen.toLong()) { PriceSource.dong(it.toInt()) },
        details = all.filter { it !== main }.take(3).joinToString(" • ") { "${it.label} ${PriceSource.dong(it.price(zone))}" }
            .ifEmpty { context.getString(R.string.fuel_zone, zone) },
        chip = PriceSource.dong(main.price(zone)),
    )

    /** " ▲ 0,5tr", or nothing when there was no earlier price. */
    private fun change(by: Long, seen: Long, write: (Long) -> String): String =
        if (seen <= 0L || by == 0L) "" else (if (by > 0) " ▲ " else " ▼ ") + write(kotlin.math.abs(by))

    fun status(
        context: Context,
        key: String,
        emoji: String,
        title: String,
        text: String,
        chip: String?,
        kind: CapsulePolicy.Kind,
        style: CapsuleLook.Style = CapsuleLook.Style.PLAIN,
        etaAtMs: Long = 0L,
        endAtMs: Long = 0L,
    ): CapsuleItem {
        val icon = CapsuleArt.emoji(emoji)
        return CapsuleItem(
            key = key, pkg = context.packageName, app = context.getString(R.string.app_name), title = title,
            text = text, appLogo = icon, largeIcon = icon, contentIntent = null, kind = kind,
            progress = 0, progressMax = 0, indeterminate = false, hasChronometer = false, countDown = false,
            whenMs = 0L, couldPopBanner = false, style = style, art = icon, pinnedChip = chip,
            etaAtMs = etaAtMs, endAtMs = endAtMs,
        )
    }

    /** One capsule for everything that arrived while the phone was locked. */
    fun summary(context: Context, key: String, items: List<CapsuleItem>): CapsuleItem {
        val last = items.last()
        return CapsuleItem(
            key = key,
            pkg = last.pkg,
            app = last.app,
            title = context.getString(R.string.capsule_missed_title, items.size),
            text = items.asReversed().map { if (it.textHidden) it.app else it.title }.distinct().take(3).joinToString(", "),
            appLogo = last.appLogo,
            largeIcon = last.largeIcon,
            contentIntent = last.contentIntent,
            kind = CapsulePolicy.Kind.SHORT,
            progress = 0,
            progressMax = 0,
            indeterminate = false,
            hasChronometer = false,
            countDown = false,
            whenMs = 0L,
            couldPopBanner = false,
            accent = last.accent,
            art = last.art,
            monoIcon = last.monoIcon,
            // Apps kept off the capsule stay off it after the unlock too.
            cardOnly = items.all { it.cardOnly },
        )
    }

    /** A sample of [style] for the try-out buttons. */
    fun sample(context: Context, key: String, style: CapsuleLook.Style, s: SettingsData): CapsuleItem {
        val logo = AppIdentity.resolveAppLogo(context, context.packageName, null, null)
        val accent = CapsuleArt.accent(logo, BRAND_COLOR)
        val (title, text) = when (style) {
            CapsuleLook.Style.CALL -> R.string.capsule_test_call_title to R.string.capsule_test_call_text
            CapsuleLook.Style.PROGRESS -> R.string.capsule_test_progress_title to R.string.capsule_test_progress_text
            else -> R.string.capsule_test_title to
                if (s.dropEnabled) R.string.drop_test_text else R.string.capsule_test_text
        }
        val progress = if (style == CapsuleLook.Style.PROGRESS) 64 else 0
        val isCall = style == CapsuleLook.Style.CALL
        val dropOn = s.dropEnabled
        val sampleCallPi = if (isCall && dropOn) {
            PendingIntent.getBroadcast(
                context,
                SAMPLE_CALL_REQUEST,
                Intent("com.horigin.app.SAMPLE_CALL").setPackage(context.packageName),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        } else {
            null
        }
        return CapsuleItem(
            key = key,
            pkg = context.packageName,
            app = context.getString(R.string.app_name),
            title = context.getString(title),
            text = context.getString(text),
            appLogo = logo,
            largeIcon = logo,
            contentIntent = null,
            kind = CapsulePolicy.Kind.SHORT,
            progress = progress,
            progressMax = if (progress > 0) 100 else 0,
            indeterminate = false,
            hasChronometer = isCall && !dropOn,
            countDown = false,
            whenMs = if (isCall) System.currentTimeMillis() else 0L,
            couldPopBanner = false,
            style = style,
            accent = accent,
            art = CapsuleArt.forStyle(style, logo, null, accent, progress, 100, false),
            actions = if (style == CapsuleLook.Style.MESSAGE && dropOn) listOf(sampleReply(context)) else emptyList(),
            incomingCall = isCall,
            callAnswer = sampleCallPi,
            callDecline = sampleCallPi,
        )
    }

    /** Reply button of the try-out card; its intent stays inside this app and nothing listens to it. */
    private fun sampleReply(context: Context): Notification.Action {
        val intent = PendingIntent.getBroadcast(
            context,
            SAMPLE_REPLY_REQUEST,
            Intent("com.horigin.app.SAMPLE_REPLY").setPackage(context.packageName),
            PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Action.Builder(null as Icon?, context.getString(R.string.drop_reply), intent)
            .addRemoteInput(RemoteInput.Builder("reply").build())
            .build()
    }
}
