package com.horigin.app.sources

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.horigin.app.core.AppSettings
import com.horigin.app.core.DebugLog
import com.horigin.app.core.IslandContent
import com.horigin.app.core.IslandKind
import com.horigin.app.core.IslandManager
import kotlin.math.max

/** Follows the active media session. Needs notification access; without it start() is a no-op. */
object MediaSource {
    private const val PAUSED_HIDE_MS = 30_000L
    private const val ART_PX = 160

    private val handler = Handler(Looper.getMainLooper())
    private var manager: MediaSessionManager? = null
    private var component: ComponentName? = null
    private var controller: MediaController? = null
    private var started = false
    private var wasPlaying = false
    private var artSource: Bitmap? = null
    private var artScaled: Bitmap? = null

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { pick(it) }

    private val callback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = publish()
        override fun onMetadataChanged(metadata: MediaMetadata?) = publish()
        override fun onSessionDestroyed() = rescan()
    }

    fun start(context: Context) {
        if (started) return
        val listener = ComponentName(context, NotifListener::class.java)
        val msm = context.getSystemService(MediaSessionManager::class.java)
        try {
            msm.addOnActiveSessionsChangedListener(sessionsListener, listener, handler)
            manager = msm
            component = listener
            started = true
            pick(msm.getActiveSessions(listener))
            DebugLog.log("Media", "started")
        } catch (e: SecurityException) {
            DebugLog.log("Media", "no notification access")
        }
    }

    fun stop() {
        if (!started) return
        started = false
        manager?.removeOnActiveSessionsChangedListener(sessionsListener)
        manager = null
        controller?.unregisterCallback(callback)
        controller = null
        artSource = null
        artScaled = null
        IslandManager.hide(IslandKind.MEDIA)
    }

    /** Re-publishes the current state, e.g. after the music switch is turned back on. */
    fun refresh() {
        if (started) rescan()
    }

    fun playPause() {
        val c = controller ?: return
        if (isPlaying(c.playbackState)) c.transportControls.pause() else c.transportControls.play()
    }

    fun next() {
        controller?.transportControls?.skipToNext()
    }

    fun previous() {
        controller?.transportControls?.skipToPrevious()
    }

    /** Package of the app whose session is shown, and its "open player" intent if it offers one. */
    val packageName: String? get() = controller?.packageName
    val sessionActivity: android.app.PendingIntent? get() = controller?.sessionActivity

    fun seekTo(positionMs: Long) {
        controller?.transportControls?.seekTo(positionMs)
    }

    private fun rescan() {
        val msm = manager ?: return
        try {
            pick(msm.getActiveSessions(component))
        } catch (e: SecurityException) {
            pick(null)
        }
    }

    private fun pick(list: List<MediaController>?) {
        // Sessions of apps on the "not shown on the island" list are ignored.
        val hidden = AppSettings.state.value.notifBlockedApps
        val allowed = list?.filter { it.packageName !in hidden }
        val chosen = allowed?.firstOrNull { isPlaying(it.playbackState) } ?: allowed?.firstOrNull()
        if (chosen?.sessionToken != controller?.sessionToken) {
            IslandManager.restore(IslandKind.MEDIA)
            wasPlaying = false
            controller?.unregisterCallback(callback)
            controller = chosen
            chosen?.registerCallback(callback, handler)
        }
        publish()
    }

    private fun isPlaying(state: PlaybackState?): Boolean =
        state?.state == PlaybackState.STATE_PLAYING || state?.state == PlaybackState.STATE_BUFFERING

    private fun publish() {
        val c = controller
        if (c == null || !AppSettings.state.value.musicEnabled) {
            IslandManager.hide(IslandKind.MEDIA)
            return
        }
        val md = c.metadata
        val state = c.playbackState
        val playing = isPlaying(state)
        // A capsule the user swiped away returns the next time playback starts.
        if (playing && !wasPlaying) IslandManager.restore(IslandKind.MEDIA)
        wasPlaying = playing
        if (md == null && !playing) {
            IslandManager.hide(IslandKind.MEDIA)
            return
        }
        val title = md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: md?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: ""
        val artist = md?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: md?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: md?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
            ?: ""
        val actions = state?.actions ?: 0L
        val content = IslandContent.Media(
            title = title,
            artist = artist,
            art = scaledArt(md),
            playing = playing,
            positionMs = max(0L, state?.position ?: 0L),
            durationMs = max(0L, md?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L),
            speed = state?.playbackSpeed?.takeIf { it > 0f } ?: 1f,
            updatedAtMs = state?.lastPositionUpdateTime?.takeIf { it > 0L } ?: SystemClock.elapsedRealtime(),
            canSeek = actions and PlaybackState.ACTION_SEEK_TO != 0L,
        )
        // A paused session lingers for a while, then makes room for lower-priority islands.
        IslandManager.show(content, if (playing) null else PAUSED_HIDE_MS)
    }

    private fun scaledArt(md: MediaMetadata?): Bitmap? {
        val src = md?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: md?.getBitmap(MediaMetadata.METADATA_KEY_ART)
            ?: md?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        if (src == null) {
            artSource = null
            artScaled = null
            return null
        }
        if (src === artSource) return artScaled
        artSource = src
        artScaled = try {
            if (src.width <= ART_PX && src.height <= ART_PX) src else Bitmap.createScaledBitmap(src, ART_PX, ART_PX, true)
        } catch (e: RuntimeException) {
            null
        }
        return artScaled
    }
}
