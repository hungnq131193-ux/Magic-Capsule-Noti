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

    /** Held in RAM only; never written to disk or logs. */
    data class Notif(
        val key: String,
        val icon: Bitmap?,
        val title: String,
        val text: String,
        val contentIntent: PendingIntent?,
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
