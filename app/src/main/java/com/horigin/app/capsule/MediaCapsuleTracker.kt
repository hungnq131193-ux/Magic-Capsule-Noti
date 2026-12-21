package com.horigin.app.capsule

import android.app.Notification
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.StatusBarNotification
import androidx.core.graphics.drawable.toBitmap
import androidx.core.os.BundleCompat
import com.horigin.app.R
import com.horigin.app.core.AppSettings
import com.horigin.app.core.DebugLog
import com.horigin.app.core.Diag
import com.horigin.app.sources.NotifListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Follows every app that plays sound through a [MediaSession] (music, films, radio, browsers) and
 * puts the current one on the capsule through [CapsuleMirror]. [MediaPanelActivity] shows the
 * player for the same [now] value when the capsule is tapped.
 */
object MediaCapsuleTracker {
    const val ACTION_PREV = "com.horigin.app.capsule.MEDIA_PREV"
    const val ACTION_PLAY_PAUSE = "com.horigin.app.capsule.MEDIA_PLAY_PAUSE"
    const val ACTION_NEXT = "com.horigin.app.capsule.MEDIA_NEXT"

    /** A paused song stays this long, so it can be resumed from the capsule. */
    private const val PAUSE_KEEP_MS = 60_000L
    private const val COVER_PX = 384
    private const val FALLBACK_COLOR = 0xFF4DA3FF.toInt()

    // Monochrome text-presentation transport symbols (U+FE0E forces non-emoji crisp glyph rendering
    // on OEM SystemUI cards that ignore Android 17's Notification.Action.STYLE_ICON_ONLY).
    internal const val GLYPH_PREV = "\u23EE\uFE0E"
    internal const val GLYPH_PAUSE = "\u23F8\uFE0E"
    internal const val GLYPH_PLAY = "\u25B6\uFE0E"
    internal const val GLYPH_NEXT = "\u23ED\uFE0E"

    /** What the capsule and the player show. */
    class NowPlaying(
        val pkg: String,
        val app: String,
        val title: String,
        val artist: String,
        val cover: Bitmap?,
        val logo: Bitmap,
        val accent: Int,
        val openIntent: PendingIntent?,
        val durationMs: Long,
        val playing: Boolean,
        val positionMs: Long,
        /** `elapsedRealtime` at which [positionMs] was right. */
        val positionAtMs: Long,
        val speed: Float,
        val canSeek: Boolean,
    )

    /** The slow part of [NowPlaying] (picture, colour, names); read again only when the song changes. */
    private class Song(
        val token: MediaSession.Token,
        val title: String,
        val artist: String,
        val app: String,
        val cover: Bitmap?,
        val logo: Bitmap,
        val accent: Int,
        val openIntent: PendingIntent?,
        val durationMs: Long,
    )

    private class TrackedController(val controller: MediaController, val callback: MediaController.Callback)

    private val main = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var manager: MediaSessionManager? = null
    private var listenerRegistered = false

    private val tracked = LinkedHashMap<MediaSession.Token, TrackedController>()
    private val latestMediaNotifByPkg = HashMap<String, StatusBarNotification>()

    private var current: MediaController? = null
    private var song: Song? = null
    private var capsuleHash = 0
    private var lastDecision = ""

    private val _now = MutableStateFlow<NowPlaying?>(null)
    val now: StateFlow<NowPlaying?> = _now

    private var pauseEnd: Runnable? = null

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { syncControllers(it) }

    /** Logs each change of mind once; playback callbacks repeat the same answer many times. */
    private fun decide(text: String) {
        if (text == lastDecision) return
        lastDecision = text
        DebugLog.log("Media", text)
    }

    private fun stateOf(c: MediaController): String =
        "${c.packageName} state=${c.playbackState?.state ?: "none"} hasTitle=${metaText(c.metadata, MediaMetadata.METADATA_KEY_TITLE).isNotEmpty()}"

    /** Everything known about players right now. No song names. */
    fun logState(context: Context) {
        val sessions = try {
            context.getSystemService(MediaSessionManager::class.java)
                .getActiveSessions(ComponentName(context, NotifListener::class.java)).map(::stateOf)
        } catch (e: RuntimeException) {
            listOf(e.javaClass.simpleName)
        }
        DebugLog.log("Media", "sessions=$sessions tracked=${tracked.values.map { stateOf(it.controller) }} " +
            "capsuleFor=${_now.value?.pkg} last=[$lastDecision]")
        NotifListener.activeNotificationsSnapshot().orEmpty().filter {
            it.notification.category == Notification.CATEGORY_TRANSPORT ||
                it.notification.extras.containsKey(Notification.EXTRA_MEDIA_SESSION)
        }.forEach { DebugLog.log("Media", "card ${cardOf(it)}") }
    }

    @Suppress("DEPRECATION")
    private fun cardOf(sbn: StatusBarNotification): String {
        val n = sbn.notification
        return "${sbn.packageName} style=${Diag.style(n)} token=${n.extras.containsKey(Notification.EXTRA_MEDIA_SESSION)} " +
            "customViews=${n.contentView != null || n.bigContentView != null} flags=0x${Integer.toHexString(n.flags)} " +
            "cat=${n.category} vendor=${Diag.vendorKeys(n)}"
    }

    fun start(listenerContext: Context) {
        val app = listenerContext.applicationContext
        appContext = app
        val msm = app.getSystemService(MediaSessionManager::class.java) ?: return
        manager = msm
        if (!listenerRegistered) {
            try {
                msm.addOnActiveSessionsChangedListener(sessionsListener, ComponentName(app, NotifListener::class.java), main)
                listenerRegistered = true
            } catch (e: RuntimeException) {
                DebugLog.log("Media", "session listener failed: ${e.javaClass.simpleName}")
                return
            }
        }
        refresh(app)
    }

    fun stop() {
        if (listenerRegistered) {
            try {
                manager?.removeOnActiveSessionsChangedListener(sessionsListener)
            } catch (_: RuntimeException) {
            }
        }
        listenerRegistered = false
        tracked.values.forEach(::unregister)
        tracked.clear()
        latestMediaNotifByPkg.clear()
        appContext?.let(::drop)
    }

    /** The capsule was cleared from outside; the next [refresh] may show it again. */
    fun forget() {
        cancelPauseEnd()
        current = null
        song = null
        capsuleHash = 0
        _now.value = null
    }

    fun stopShowing(context: Context) = drop(context.applicationContext)

    private fun drop(context: Context) {
        val had = current != null
        forget()
        if (had) CapsuleMirror.hideMedia(context)
    }

    /** Buttons of the notification. After a process restart the player has to be found again first. */
    fun onTransportAction(context: Context, action: String?) {
        if (current == null) refresh(context)
        when (action) {
            ACTION_PREV -> previous()
            ACTION_NEXT -> next()
            ACTION_PLAY_PAUSE -> playPause()
        }
    }

    fun previous() = control { skipToPrevious() }

    fun next() = control { skipToNext() }

    fun playPause() {
        val liveState = current?.playbackState?.state
        val playing = if (liveState != null && liveState != PlaybackState.STATE_NONE) {
            CapsulePolicy.isMediaPlaying(liveState)
        } else {
            _now.value?.playing == true
        }
        control { if (playing) pause() else play() }
    }

    fun seekTo(positionMs: Long) {
        val target = positionMs.coerceAtLeast(0L)
        _now.value?.let { cur ->
            val bounded = if (cur.durationMs > 0L) target.coerceAtMost(cur.durationMs) else target
            _now.value = NowPlaying(
                pkg = cur.pkg,
                app = cur.app,
                title = cur.title,
                artist = cur.artist,
                cover = cur.cover,
                logo = cur.logo,
                accent = cur.accent,
                openIntent = cur.openIntent,
                durationMs = cur.durationMs,
                playing = cur.playing,
                positionMs = bounded,
                positionAtMs = SystemClock.elapsedRealtime(),
                speed = cur.speed,
                canSeek = cur.canSeek,
            )
        }
        control { seekTo(target) }
    }

    private fun control(block: MediaController.TransportControls.() -> Unit) {
        try {
            current?.transportControls?.block()
        } catch (e: RuntimeException) {
            DebugLog.log("Media", "control failed: ${e.javaClass.simpleName}")
        }
    }

    /** Re-reads all active media sessions (settings changed, listener connected, player opened). */
    fun refresh(context: Context) {
        val app = context.applicationContext
        appContext = app
        val msm = manager ?: app.getSystemService(MediaSessionManager::class.java) ?: return
        manager = msm
        val list = try {
            msm.getActiveSessions(ComponentName(app, NotifListener::class.java))
        } catch (e: RuntimeException) {
            DebugLog.log("Media", "getActiveSessions failed: ${e.javaClass.simpleName}")
            null
        }
        if (list != null) syncControllers(list) else reconcile(app)
    }

    /** Hook when a `MediaStyle` or `CATEGORY_TRANSPORT` notification arrives in [NotifListener]. */
    fun onMediaNotification(context: Context, sbn: StatusBarNotification) {
        val app = context.applicationContext
        appContext = app
        if (sbn.packageName == app.packageName) return
        val n = sbn.notification ?: return
        latestMediaNotifByPkg[sbn.packageName] = sbn
        DebugLog.log("Media", "card ${cardOf(sbn)}")
        // Some players put the picture only on their card, and only after the song has started.
        if (current?.packageName == sbn.packageName && song?.cover == null) song = null
        val token = try {
            BundleCompat.getParcelable(n.extras, Notification.EXTRA_MEDIA_SESSION, MediaSession.Token::class.java)
        } catch (_: RuntimeException) {
            null
        }
        if (token != null && token !in tracked) {
            try {
                val controller = MediaController(app, token)
                if (controller.packageName != app.packageName) register(token, controller)
            } catch (_: RuntimeException) {
            }
        }
        reconcile(app)
    }

    private fun syncControllers(controllers: List<MediaController>?) {
        val app = appContext ?: return
        val external = controllers.orEmpty().filter { it.packageName != app.packageName }
        val live = external.mapTo(HashSet()) { it.sessionToken }
        val gone = tracked.keys.filter { it !in live }
        gone.forEach { tracked.remove(it)?.let(::unregister) }
        external.forEach { if (it.sessionToken !in tracked) register(it.sessionToken, it) }
        reconcile(app)
    }

    private fun register(token: MediaSession.Token, controller: MediaController) {
        val callback = object : MediaController.Callback() {
            override fun onPlaybackStateChanged(state: PlaybackState?) {
                appContext?.let(::reconcile)
            }

            override fun onMetadataChanged(metadata: MediaMetadata?) {
                if (song?.token == token) song = null
                appContext?.let(::reconcile)
            }

            override fun onSessionDestroyed() {
                tracked.remove(token)?.let(::unregister)
                appContext?.let(::reconcile)
            }
        }
        try {
            controller.registerCallback(callback, main)
            tracked[token] = TrackedController(controller, callback)
        } catch (e: RuntimeException) {
            DebugLog.log("Media", "registerCallback failed: ${e.javaClass.simpleName}")
        }
    }

    private fun unregister(entry: TrackedController) {
        try {
            entry.controller.unregisterCallback(entry.callback)
        } catch (_: RuntimeException) {
        }
    }

    private fun reconcile(context: Context) {
        val s = AppSettings.state.value
        if (!s.capsuleEnabled || !s.capsuleMusicEnabled) {
            decide("nothing: enabled=${s.capsuleEnabled} music=${s.capsuleMusicEnabled}")
            drop(context)
            return
        }
        val allowed = tracked.values.map { it.controller }.filter {
            CapsulePolicy.isAppAllowed(it.packageName, context.packageName, s.capsuleAllApps, s.capsuleApps, s.capsuleBlockedApps)
        }
        val mine = current?.let { c -> allowed.firstOrNull { it.sessionToken == c.sessionToken } }
        val mineState = mine?.playbackState?.state ?: PlaybackState.STATE_NONE
        val pick = when {
            mine != null && CapsulePolicy.isMediaPlaying(mineState) -> mine
            else -> allowed.firstOrNull { CapsulePolicy.isMediaPlaying(it.playbackState?.state ?: PlaybackState.STATE_NONE) }
                ?: mine?.takeIf { mineState == PlaybackState.STATE_PAUSED || CapsulePolicy.isMediaBetween(mineState) }
        }
        if (pick == null) {
            decide("nothing: no allowed app is playing, seen=${tracked.values.map { stateOf(it.controller) }}")
            drop(context)
            return
        }
        // A short gap (buffering, next track) keeps showing what was there before.
        val playing = when {
            pick !== mine || CapsulePolicy.isMediaPlaying(mineState) -> true
            mineState == PlaybackState.STATE_PAUSED -> false
            else -> _now.value?.playing != false
        }
        current = pick
        show(context, pick, playing)
    }

    private fun show(context: Context, controller: MediaController, playing: Boolean) {
        val pkg = controller.packageName
        val info = song?.takeIf { it.token == controller.sessionToken } ?: readSong(context, controller).also { song = it }
        val pb = controller.playbackState
        val before = _now.value
        val next = NowPlaying(
            pkg = pkg,
            app = info.app,
            title = info.title,
            artist = info.artist,
            cover = info.cover,
            logo = info.logo,
            accent = info.accent,
            openIntent = info.openIntent,
            durationMs = info.durationMs,
            playing = playing,
            positionMs = (pb?.position ?: 0L).coerceAtLeast(0L),
            positionAtMs = pb?.lastPositionUpdateTime?.takeIf { it > 0L } ?: SystemClock.elapsedRealtime(),
            speed = pb?.playbackSpeed?.takeIf { it > 0f } ?: 1f,
            canSeek = ((pb?.actions ?: 0L) and PlaybackState.ACTION_SEEK_TO) != 0L,
        )
        _now.value = next

        if (playing) {
            cancelPauseEnd()
            if (before?.playing == false) CapsuleMirror.allowMedia()
        } else if (pauseEnd == null) {
            pauseEnd = Runnable {
                pauseEnd = null
                decide("nothing: paused for ${PAUSE_KEEP_MS / 1000}s")
                drop(context)
            }.also { main.postDelayed(it, PAUSE_KEEP_MS) }
        }

        // The position moves all the time but is only drawn in the player, not on the capsule.
        val hash = listOf(pkg, next.title, next.artist, next.accent, next.cover != null, playing).hashCode()
        if (hash == capsuleHash) return
        capsuleHash = hash
        decide("capsule for $pkg playing=$playing cover=${next.cover != null}")
        CapsuleMirror.showMedia(
            context = context,
            media = next,
            actions = listOf(
                buildAction(context, R.drawable.ic_media_prev, GLYPH_PREV, ACTION_PREV, 1, primary = false, semantic = 0),
                if (playing) {
                    buildAction(
                        context,
                        R.drawable.ic_media_pause,
                        GLYPH_PAUSE,
                        ACTION_PLAY_PAUSE,
                        2,
                        primary = true,
                        semantic = if (android.os.Build.VERSION.SDK_INT >= 37) Notification.Action.SEMANTIC_ACTION_PAUSE else 0,
                    )
                } else {
                    buildAction(
                        context,
                        R.drawable.ic_media_play,
                        GLYPH_PLAY,
                        ACTION_PLAY_PAUSE,
                        2,
                        primary = true,
                        semantic = if (android.os.Build.VERSION.SDK_INT >= 37) Notification.Action.SEMANTIC_ACTION_PLAY else 0,
                    )
                },
                buildAction(context, R.drawable.ic_media_next, GLYPH_NEXT, ACTION_NEXT, 3, primary = false, semantic = 0),
            ),
            // The system clears a paused capsule by itself if this process is frozen or killed.
            holdMs = if (playing) null else PAUSE_KEEP_MS,
        )
    }

    private fun cancelPauseEnd() {
        pauseEnd?.let(main::removeCallbacks)
        pauseEnd = null
    }

    /** Song, artist (or app) and picture, from the session first and the app's card second. */
    private fun readSong(context: Context, controller: MediaController): Song {
        val pkg = controller.packageName
        val sbn = latestMediaNotifByPkg[pkg]
        val n = sbn?.notification
        val extras = n?.extras
        val meta = controller.metadata
        val rawTitle = metaText(meta, MediaMetadata.METADATA_KEY_TITLE)
            .ifEmpty { metaText(meta, MediaMetadata.METADATA_KEY_DISPLAY_TITLE) }
            .ifEmpty { extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim() }
        val rawArtist = metaText(meta, MediaMetadata.METADATA_KEY_ARTIST)
            .ifEmpty { metaText(meta, MediaMetadata.METADATA_KEY_ALBUM_ARTIST) }
            .ifEmpty { metaText(meta, MediaMetadata.METADATA_KEY_ALBUM) }
            .ifEmpty { metaText(meta, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) }
            .ifEmpty { extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty().trim() }
        val app = CapsuleMirror.resolveAppLabel(context, pkg, n)
        val (title, artist) = CapsulePolicy.formatMediaText(
            songTitle = rawTitle,
            artist = rawArtist,
            appName = app,
            fallbackTitle = context.getString(R.string.capsule_music_playing),
        )
        val picture = metaBitmap(meta, MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metaBitmap(meta, MediaMetadata.METADATA_KEY_ART)
            ?: metaBitmap(meta, MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            ?: n?.getLargeIcon()?.let { icon -> runCatching { icon.loadDrawable(context)?.toBitmap() }.getOrNull() }
        val cover = CapsuleMirror.scaleBitmapSafe(picture, COVER_PX)
        val logo = CapsuleMirror.resolveAppLogo(context, pkg, n, sbn?.user)
        return Song(
            token = controller.sessionToken,
            title = title,
            artist = artist,
            app = app,
            cover = cover,
            logo = logo,
            accent = CapsuleArt.accent(cover ?: logo, FALLBACK_COLOR),
            openIntent = controller.sessionActivity ?: n?.contentIntent,
            durationMs = meta?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0L) ?: 0L,
        )
    }

    private fun buildAction(
        context: Context,
        icon: Int,
        glyph: String,
        action: String,
        requestCode: Int,
        primary: Boolean,
        semantic: Int,
    ): Notification.Action {
        val builder = Notification.Action.Builder(
            Icon.createWithResource(context, icon),
            glyph,
            PendingIntent.getBroadcast(
                context,
                requestCode,
                Intent(context, MediaActionReceiver::class.java).setAction(action),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )
        if (semantic != 0) runCatching { builder.setSemanticAction(semantic) }
        if (android.os.Build.VERSION.SDK_INT >= 37) {
            runCatching {
                builder.setStyleHint(Notification.Action.STYLE_ICON_ONLY)
                builder.setEmphasisHint(
                    if (primary) Notification.Action.EMPHASIS_PRIMARY else Notification.Action.EMPHASIS_SECONDARY,
                )
            }
        }
        return builder.build()
    }

    private fun metaText(meta: MediaMetadata?, key: String): String = meta?.getText(key)?.toString().orEmpty().trim()

    private fun metaBitmap(meta: MediaMetadata?, key: String): Bitmap? = try {
        meta?.getBitmap(key)
    } catch (_: RuntimeException) {
        null
    }
}
