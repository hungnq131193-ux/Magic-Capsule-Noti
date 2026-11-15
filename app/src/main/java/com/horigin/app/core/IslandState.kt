package com.horigin.app.core

import android.app.PendingIntent
import android.graphics.Bitmap

/** Island content types, highest priority first: call > transfer progress > music > charging > notification > info. */
enum class IslandKind { CALL, PROGRESS, MEDIA, CHARGE, NOTIF, INFO }

sealed class IslandContent {
    abstract val kind: IslandKind

    data class Media(
        val title: String,
        val artist: String,
        val art: Bitmap?,
        val playing: Boolean,
        val positionMs: Long,
        val durationMs: Long,
        val speed: Float,
        /** SystemClock.elapsedRealtime() at which [positionMs] was valid. */
        val updatedAtMs: Long,
        val canSeek: Boolean,
    ) : IslandContent() {
        override val kind get() = IslandKind.MEDIA
    }

    data class Charge(val percent: Int, val charging: Boolean) : IslandContent() {
        override val kind get() = IslandKind.CHARGE
    }

    data class CallAction(val label: String, val intent: PendingIntent)

    /** A call notification (CATEGORY_CALL / CallStyle) from the dialer or any OTT app. RAM only. */
    data class Call(
        val key: String,
        val icon: Bitmap?,
        val name: String,
        val subtitle: String,
        /** Wall-clock start of the call when the notification shows a chronometer, else null. */
        val sinceMs: Long?,
        val answer: PendingIntent?,
        val decline: PendingIntent?,
        val hangUp: PendingIntent?,
        /** Used when the notification does not expose CallStyle intents. */
        val otherActions: List<CallAction>,
        /** Ringing, not answered yet. */
        val incoming: Boolean = false,
        /** Caller's picture when the app provides one. */
        val avatar: Bitmap? = null,
        val app: String = "",
        val contentIntent: PendingIntent? = null,
    ) : IslandContent() {
        override val kind get() = IslandKind.CALL
    }

    data class Progress(
        val key: String,
        val icon: Bitmap?,
        val title: String,
        val percent: Int,
        val done: Boolean,
    ) : IslandContent() {
        override val kind get() = IslandKind.PROGRESS
    }

    /** RAM usage and/or noise level; a null part is switched off. */
    data class Info(
        val ramUsedBytes: Long?,
        val ramTotalBytes: Long,
        val showDb: Boolean,
        /** null while the microphone is not delivering data yet. */
        val db: Int?,
        val dbAverage: Int? = null,
        val dbPeak: Int? = null,
        val weather: com.horigin.app.sources.WeatherSource.Weather? = null,
        val lunar: com.horigin.app.sources.LunarCalendar.LunarDate? = null,
        /** The closed capsule shows the lunar date now (it takes turns with the other parts). */
        val lunarTurn: Boolean = false,
    ) : IslandContent() {
        override val kind get() = IslandKind.INFO
    }

    /** Held in RAM only; never written to disk or logs. */
    data class Notif(
        val key: String,
        val icon: Bitmap?,
        val title: String,
        val text: String,
        val contentIntent: PendingIntent?,
        /** Display name of the app that posted it. */
        val app: String = "",
    ) : IslandContent() {
        override val kind get() = IslandKind.NOTIF
    }
}

data class IslandUiState(
    val primary: IslandContent? = null,
    val secondary: IslandContent? = null,
    val expanded: Boolean = false,
)

/** Pure priority resolution: the two highest-priority items become primary and secondary. */
fun resolveIsland(contents: Collection<IslandContent>, expanded: Boolean, dual: Boolean): IslandUiState {
    val sorted = contents.sortedBy { it.kind.ordinal }
    return IslandUiState(
        primary = sorted.getOrNull(0),
        secondary = if (dual) sorted.getOrNull(1) else null,
        expanded = expanded,
    )
}
