package com.horigin.app.capsule

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import com.horigin.app.R
import com.horigin.app.core.SettingsData
import com.horigin.app.sources.WeatherSource

/** Events that come from this app itself: weather, status lines, the try-out samples and the summary after unlock. */
internal object OwnItems {
    private const val SAMPLE_REPLY_REQUEST = CapsulePoster.CAPSULE_NOTIFICATION_ID + 1
    private const val SAMPLE_CALL_REQUEST = CapsulePoster.CAPSULE_NOTIFICATION_ID + 3

    class WeatherLine(val emoji: String, val title: String, val details: String, val chip: String?, val rainAtMs: Long)

    fun weather(context: Context, w: WeatherSource.Weather): WeatherLine {
        val label = context.getString(WeatherSource.label(w.code))
        val nowMs = System.currentTimeMillis()
        val rainAt = w.rainAtMs.takeIf { it - nowMs >= 60_000L } ?: 0L
        val aqiBad = (w.aqi ?: 0) >= WeatherSource.AQI_ALERT
        val uvHigh = w.isDay && w.uv >= WeatherSource.UV_ALERT
        // Rain soon takes the chip (the system counts the minutes). Bad air and strong sun take turns with
        // the temperature, one per 30 s refresh, so the weather itself stays visible (Hà Nội AQI is often > 150).
        val temp = Triple(WeatherSource.emoji(w), "${w.tempC}° $label", null as String?)
        val alerts = listOfNotNull(
            if (aqiBad) Triple("😷", "AQI ${w.aqi}", context.getString(R.string.weather_aqi_bad, w.aqi ?: 0)) else null,
            if (uvHigh) Triple("🕶️", "UV ${w.uv}", context.getString(R.string.weather_uv_high, w.uv)) else null,
        )
        val turns = listOf(temp) + alerts
        val (emoji, chip, head) = if (rainAt > 0L) {
            Triple("🌧️", null, context.getString(R.string.weather_rain_soon))
        } else {
            turns[CapsuleLook.weatherTurn(nowMs, turns.size, WeatherSource.REFRESH_MS)]
        }
        val details = listOfNotNull(
            context.getString(R.string.weather_feels, w.feelsC),
            w.rainInHours?.let { context.getString(R.string.weather_rain_warning, maxOf(it, 1), w.rainProbability) }
                ?: context.getString(R.string.weather_humidity, w.humidity),
            w.aqi?.let { "AQI $it" },
            if (w.isDay) "UV ${w.uv}" else null,
        ).joinToString(" • ")
        val title = listOfNotNull(head, "${w.tempC}°C $label", w.place).joinToString(" · ")
        return WeatherLine(emoji, title, details, chip, rainAt)
    }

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
