package com.horigin.app.capsule

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.media.AudioAttributes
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
import com.horigin.app.core.PermissionChecker
import com.horigin.app.sources.NotifListener

/**
 * Bridges active Android [MediaController] sessions onto HONOR MagicOS's real Magic Capsule media
 * player (`MediaSession` + `Notification.MediaStyle`), instead of a plain-text capsule:
 *
 * - Apps that already post a standard `Notification.MediaStyle` notification are left untouched so
 *   MagicOS renders their native Magic Capsule media player directly (no text override, no duplicate
 *   card in the shade).
 * - Apps playing audio/video via `MediaSession` without a standard `Notification.MediaStyle`
 *   notification (browsers, video apps, custom `RemoteViews` players) are bridged through an active
 *   proxy [MediaSession] + `Notification.MediaStyle` forwarding Play/Pause/Prev/Next/Seek directly
 *   to the source [MediaController].
 * - While a new message or ongoing live activity is displayed by [CapsuleMirror], the proxy media
 *   capsule yields (`setPreempted(true)`) and automatically resumes once the alert finishes.
 */
object MediaCapsuleTracker {
    const val ACTION_PREV = "com.horigin.app.capsule.MEDIA_PREV"
    const val ACTION_PLAY_PAUSE = "com.horigin.app.capsule.MEDIA_PLAY_PAUSE"
    const val ACTION_NEXT = "com.horigin.app.capsule.MEDIA_NEXT"

    private const val MEDIA_CHANNEL_ID = "capsule_media_player"
    private const val MEDIA_NOTIFICATION_ID = 0x484F524D
    private const val PROXY_SESSION_TAG = "horigin_media_proxy"
    private const val ART_PX = 256
    private const val STATE_BUFFERING = PlaybackState.STATE_BUFFERING

    private val SUPPORTED_ACTIONS: Long =
        PlaybackState.ACTION_PLAY or
            PlaybackState.ACTION_PAUSE or
            PlaybackState.ACTION_PLAY_PAUSE or
            PlaybackState.ACTION_STOP or
            PlaybackState.ACTION_SKIP_TO_PREVIOUS or
            PlaybackState.ACTION_SKIP_TO_NEXT or
            PlaybackState.ACTION_SEEK_TO

    private val main = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var manager: MediaSessionManager? = null
    private var listenerRegistered = false
    private var preempted = false

    private val tracked = HashMap<MediaSession.Token, TrackedController>()
    private val latestMediaNotifByPkg = HashMap<String, StatusBarNotification>()

    private var proxySession: MediaSession? = null
    private var capsulePkg: String? = null
    private var capsuleHash = 0
    private var activeController: MediaController? = null
    private var activeProxyPkg: String? = null
    private var lastProxyHash: Int = 0

    private var lastDecision = ""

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
            "preempted=$preempted proxyFor=$activeProxyPkg capsuleFor=$capsulePkg last=[$lastDecision]")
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

    private class TrackedController(
        val controller: MediaController,
        val callback: MediaController.Callback,
    )

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list ->
        syncControllers(list)
    }

    private val proxyCallback = object : MediaSession.Callback() {
        override fun onPlay() {
            try {
                activeController?.transportControls?.play()
            } catch (_: RuntimeException) {
            }
        }

        override fun onPause() {
            try {
                activeController?.transportControls?.pause()
            } catch (_: RuntimeException) {
            }
        }

        override fun onStop() {
            try {
                activeController?.transportControls?.stop()
            } catch (_: RuntimeException) {
            }
        }

        override fun onSkipToNext() {
            try {
                activeController?.transportControls?.skipToNext()
            } catch (_: RuntimeException) {
            }
        }

        override fun onSkipToPrevious() {
            try {
                activeController?.transportControls?.skipToPrevious()
            } catch (_: RuntimeException) {
            }
        }

        override fun onSeekTo(pos: Long) {
            try {
                activeController?.transportControls?.seekTo(pos)
            } catch (_: RuntimeException) {
            }
        }
    }

    fun start(listenerContext: Context) {
        val app = listenerContext.applicationContext
        appContext = app
        preempted = CapsuleMirror.hasActiveForegroundCapsule()
        val msm = app.getSystemService(MediaSessionManager::class.java) ?: return
        manager = msm
        val cn = ComponentName(app, NotifListener::class.java)
        if (!listenerRegistered) {
            try {
                msm.addOnActiveSessionsChangedListener(sessionsListener, cn, main)
                listenerRegistered = true
            } catch (e: SecurityException) {
                DebugLog.log("Media", "session listener denied: ${e.javaClass.simpleName}")
                return
            } catch (e: RuntimeException) {
                DebugLog.log("Media", "session listener failed: ${e.javaClass.simpleName}")
                return
            }
        }
        refresh(app)
    }

    fun stop() {
        val msm = manager
        if (listenerRegistered && msm != null) {
            try {
                msm.removeOnActiveSessionsChangedListener(sessionsListener)
            } catch (_: RuntimeException) {
            }
        }
        listenerRegistered = false
        for (entry in tracked.values) {
            try {
                entry.controller.unregisterCallback(entry.callback)
            } catch (_: RuntimeException) {
            }
        }
        tracked.clear()
        latestMediaNotifByPkg.clear()
        appContext?.let {
            hideProxy(it, releaseSession = true)
            dropCapsule(it)
        }
    }

    /** Temporarily suspends/restores the proxy media player while a notification owns Magic Capsule. */
    fun setPreempted(context: Context, value: Boolean) {
        val app = context.applicationContext
        appContext = app
        if (preempted == value) return
        preempted = value
        if (value) {
            hideProxy(app, releaseSession = false)
        } else {
            refresh(app)
        }
    }

    fun clearProxy(context: Context) {
        hideProxy(context.applicationContext, releaseSession = false)
    }

    /** Dispatches Prev / Play-Pause / Next button taps from [MediaActionReceiver]. */
    fun onTransportAction(context: Context, action: String?) {
        appContext = context.applicationContext
        val ctrl = activeController ?: tracked.values
            .firstOrNull { CapsulePolicy.isMediaPlaying(it.controller.playbackState?.state ?: 0) }
            ?.controller
            ?: return
        try {
            when (action) {
                ACTION_PREV -> ctrl.transportControls.skipToPrevious()
                ACTION_NEXT -> ctrl.transportControls.skipToNext()
                ACTION_PLAY_PAUSE -> {
                    val state = ctrl.playbackState?.state ?: PlaybackState.STATE_NONE
                    if (CapsulePolicy.isMediaPlaying(state)) {
                        ctrl.transportControls.pause()
                    } else {
                        ctrl.transportControls.play()
                    }
                }
            }
        } catch (_: RuntimeException) {
        }
    }

    /** Re-reads all active media sessions (e.g. when user toggles music, app list, or preemption ends). */
    fun refresh(context: Context) {
        val app = context.applicationContext
        appContext = app
        val msm = manager ?: app.getSystemService(MediaSessionManager::class.java) ?: return
        manager = msm
        val cn = ComponentName(app, NotifListener::class.java)
        val list = try {
            msm.getActiveSessions(cn)
        } catch (e: RuntimeException) {
            DebugLog.log("Media", "getActiveSessions failed: ${e.javaClass.simpleName}")
            null
        }
        if (list != null) {
            syncControllers(list)
        } else {
            reconcileBestSession(app)
        }
    }

    /** Hook when a `MediaStyle` or `CATEGORY_TRANSPORT` notification arrives in [NotifListener]. */
    fun onMediaNotification(context: Context, sbn: StatusBarNotification) {
        val app = context.applicationContext
        appContext = app
        if (sbn.packageName == app.packageName) return
        val n = sbn.notification ?: return
        latestMediaNotifByPkg[sbn.packageName] = sbn
        DebugLog.log("Media", "card ${cardOf(sbn)}")
        val token = try {
            BundleCompat.getParcelable(n.extras, Notification.EXTRA_MEDIA_SESSION, MediaSession.Token::class.java)
        } catch (_: RuntimeException) {
            null
        }
        if (token != null && token !in tracked) {
            try {
                val controller = MediaController(app, token)
                if (controller.packageName != app.packageName) {
                    registerController(token, controller)
                }
            } catch (_: RuntimeException) {
            }
        }
        reconcileBestSession(app)
    }

    private fun syncControllers(controllers: List<MediaController>?) {
        val app = appContext ?: return
        val external = controllers.orEmpty().filter { it.packageName != app.packageName }
        val currentTokens = external.mapTo(HashSet()) { it.sessionToken }

        val it = tracked.entries.iterator()
        while (it.hasNext()) {
            val (token, entry) = it.next()
            if (token !in currentTokens) {
                try {
                    entry.controller.unregisterCallback(entry.callback)
                } catch (_: RuntimeException) {
                }
                it.remove()
            }
        }

        for (controller in external) {
            val token = controller.sessionToken
            if (token !in tracked) {
                registerController(token, controller)
            }
        }
        reconcileBestSession(app)
    }

    private fun registerController(token: MediaSession.Token, controller: MediaController) {
        val callback = object : MediaController.Callback() {
            override fun onPlaybackStateChanged(state: PlaybackState?) {
                appContext?.let(::reconcileBestSession)
            }

            override fun onMetadataChanged(metadata: MediaMetadata?) {
                appContext?.let(::reconcileBestSession)
            }

            override fun onSessionDestroyed() {
                tracked.remove(token)?.let {
                    try {
                        it.controller.unregisterCallback(it.callback)
                    } catch (_: RuntimeException) {
                    }
                }
                appContext?.let(::reconcileBestSession)
            }
        }
        try {
            controller.registerCallback(callback, main)
            tracked[token] = TrackedController(controller, callback)
        } catch (e: RuntimeException) {
            DebugLog.log("Media", "registerCallback failed: ${e.javaClass.simpleName}")
        }
    }

    private fun reconcileBestSession(context: Context) {
        val s = AppSettings.state.value
        if (!s.capsuleEnabled || !s.capsuleMusicEnabled) {
            decide("nothing: enabled=${s.capsuleEnabled} music=${s.capsuleMusicEnabled}")
            hideProxy(context, releaseSession = false)
            dropCapsule(context)
            return
        }

        val playing = tracked.values.map { it.controller }.firstOrNull { ctrl ->
            val pkg = ctrl.packageName
            CapsulePolicy.isAppAllowed(pkg, context.packageName, s.capsuleAllApps, s.capsuleApps, s.capsuleBlockedApps) &&
                CapsulePolicy.isMediaPlaying(ctrl.playbackState?.state ?: PlaybackState.STATE_NONE)
        }

        if (playing == null) {
            decide("nothing: no allowed app is playing, seen=${tracked.values.map { stateOf(it.controller) }}")
            // Keep what is visible during brief track-switch buffering.
            val bufferingActive = (activeProxyPkg ?: capsulePkg)?.let { activePkg ->
                tracked.values.any {
                    it.controller.packageName == activePkg &&
                        (it.controller.playbackState?.state ?: 0) == STATE_BUFFERING
                }
            } == true
            if (!bufferingActive) {
                hideProxy(context, releaseSession = false)
                dropCapsule(context)
            }
            return
        }

        activeController = playing
        val pkg = playing.packageName
        if (hasNativeStandardMediaNotif(pkg)) {
            // The app has its own media card, but MagicOS did not lift it onto the capsule (0.8.5-log1),
            // so the song goes on our own capsule. CapsuleMirror puts messages and calls before it.
            hideProxy(context, releaseSession = false)
            showOnCapsule(context, playing, latestMediaNotifByPkg[pkg])
            return
        }

        dropCapsule(context)
        if (preempted) {
            decide("nothing: messageShowing=true")
            hideProxy(context, releaseSession = false)
            return
        }
        decide("own player for $pkg: it has no standard media card")
        postProxyMediaPlayer(context, playing, latestMediaNotifByPkg[pkg])
    }

    private fun showOnCapsule(context: Context, controller: MediaController, sbn: StatusBarNotification?) {
        val pkg = controller.packageName
        val n = sbn?.notification
        val meta = controller.metadata
        val (title, subtitle, appName) = mediaText(context, pkg, meta, n)
        val cover = metaBitmap(meta, MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metaBitmap(meta, MediaMetadata.METADATA_KEY_ART)
            ?: n?.getLargeIcon()?.let { icon -> runCatching { icon.loadDrawable(context)?.toBitmap() }.getOrNull() }
        val hash = listOf(pkg, title, subtitle, cover != null).hashCode()
        if (capsulePkg == pkg && capsuleHash == hash) return
        capsulePkg = pkg
        capsuleHash = hash
        decide("capsule for $pkg: its own media card is not on the capsule")
        CapsuleMirror.showMedia(
            context = context,
            pkg = pkg,
            app = appName,
            title = title,
            text = subtitle,
            logo = CapsuleMirror.resolveAppLogo(context, pkg, n, sbn?.user),
            cover = CapsuleMirror.scaleBitmapSafe(cover, CapsuleMirror.ICON_PX),
            contentIntent = controller.sessionActivity ?: n?.contentIntent,
            actions = listOf(
                buildAction(context, R.drawable.ic_media_pause, R.string.capsule_media_pause, ACTION_PLAY_PAUSE, 2),
                buildAction(context, R.drawable.ic_media_next, R.string.capsule_media_next, ACTION_NEXT, 3),
            ),
        )
    }

    private fun dropCapsule(context: Context) {
        if (capsulePkg == null) return
        capsulePkg = null
        capsuleHash = 0
        CapsuleMirror.hideMedia(context)
    }

    /** Song, artist (or app) and app name, from the session first and the app's card second. */
    private fun mediaText(context: Context, pkg: String, meta: MediaMetadata?, n: Notification?): Triple<String, String, String> {
        val extras = n?.extras
        val rawSong = metaText(meta, MediaMetadata.METADATA_KEY_TITLE)
            .ifEmpty { metaText(meta, MediaMetadata.METADATA_KEY_DISPLAY_TITLE) }
            .ifEmpty { extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim() }
        val rawArtist = metaText(meta, MediaMetadata.METADATA_KEY_ARTIST)
            .ifEmpty { metaText(meta, MediaMetadata.METADATA_KEY_ALBUM_ARTIST) }
            .ifEmpty { metaText(meta, MediaMetadata.METADATA_KEY_ALBUM) }
            .ifEmpty { metaText(meta, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) }
            .ifEmpty { extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty().trim() }
        val appName = CapsuleMirror.resolveAppLabel(context, pkg, n)
        val (title, subtitle) = CapsulePolicy.formatMediaText(
            songTitle = rawSong,
            artist = rawArtist,
            appName = appName,
            fallbackTitle = context.getString(R.string.capsule_music_playing),
        )
        return Triple(title, subtitle, appName)
    }

    @Suppress("DEPRECATION")
    private fun hasNativeStandardMediaNotif(pkg: String): Boolean {
        val list = NotifListener.activeNotificationsSnapshot() ?: return false
        return list.any { sbn ->
            if (sbn.packageName != pkg) return@any false
            val n = sbn.notification ?: return@any false
            val extras = n.extras
            val hasToken = extras.containsKey(Notification.EXTRA_MEDIA_SESSION)
            val template = extras.getString(Notification.EXTRA_TEMPLATE)
            val hasCustom = n.contentView != null || n.bigContentView != null
            CapsulePolicy.isStandardMediaNotification(hasToken, template, hasCustom)
        }
    }

    private fun postProxyMediaPlayer(
        context: Context,
        controller: MediaController,
        fallbackSbn: StatusBarNotification?,
    ) {
        if (!PermissionChecker.canPostNotifications(context)) return
        val pkg = controller.packageName
        val fallbackNotif = fallbackSbn?.notification
        val meta = controller.metadata

        val album = metaText(meta, MediaMetadata.METADATA_KEY_ALBUM)
        val duration = try {
            meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L
        } catch (_: RuntimeException) {
            0L
        }

        val (title, subtitle, appName) = mediaText(context, pkg, meta, fallbackNotif)

        val pb = controller.playbackState
        val position = (pb?.position ?: 0L).coerceAtLeast(0L)
        val speed = pb?.playbackSpeed?.takeIf { it > 0f } ?: 1f
        val updateTime = pb?.lastPositionUpdateTime?.takeIf { it > 0L } ?: SystemClock.elapsedRealtime()

        val rawArt = metaBitmap(meta, MediaMetadata.METADATA_KEY_ALBUM_ART)
            ?: metaBitmap(meta, MediaMetadata.METADATA_KEY_ART)
            ?: metaBitmap(meta, MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        val appLogo = CapsuleMirror.resolveAppLogo(context, pkg, fallbackNotif, fallbackSbn?.user)
        val artBitmap = CapsuleMirror.scaleBitmapSafe(rawArt, ART_PX) ?: appLogo

        val openIntent = CapsuleMirror.openAppPendingIntent(
            context = context,
            pkg = pkg,
            contentIntent = controller.sessionActivity ?: fallbackNotif?.contentIntent,
            requestCode = MEDIA_NOTIFICATION_ID,
        )

        val session = ensureProxySession(context)
        session.setSessionActivity(openIntent)
        val metaBuilder = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_ARTIST, subtitle)
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, subtitle)
            .putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, artBitmap)
        if (album.isNotEmpty()) metaBuilder.putString(MediaMetadata.METADATA_KEY_ALBUM, album)
        if (duration > 0L) metaBuilder.putLong(MediaMetadata.METADATA_KEY_DURATION, duration)
        session.setMetadata(metaBuilder.build())

        val stateObj = PlaybackState.Builder()
            .setActions(SUPPORTED_ACTIONS)
            .setState(PlaybackState.STATE_PLAYING, position, speed, updateTime)
            .build()
        session.setPlaybackState(stateObj)
        if (!session.isActive) session.isActive = true

        val hash = listOf(pkg, title, subtitle, duration, rawArt != null).hashCode()
        if (activeProxyPkg == pkg && lastProxyHash == hash) return
        activeProxyPkg = pkg
        lastProxyHash = hash

        val nm = context.getSystemService(NotificationManager::class.java)
        ensureMediaChannel(context, nm)
        val notif = Notification.Builder(context, MEDIA_CHANNEL_ID)
            .setSmallIcon(Icon.createWithBitmap(appLogo))
            .setLargeIcon(Icon.createWithBitmap(artBitmap))
            .setContentTitle(title)
            .setContentText(subtitle)
            .setSubText(appName.ifEmpty { subtitle })
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setLocalOnly(true)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setCategory(Notification.CATEGORY_TRANSPORT)
            .setContentIntent(openIntent)
            .addAction(buildAction(context, R.drawable.ic_media_prev, R.string.capsule_media_prev, ACTION_PREV, 1))
            .addAction(
                buildAction(context, R.drawable.ic_media_pause, R.string.capsule_media_pause, ACTION_PLAY_PAUSE, 2),
            )
            .addAction(buildAction(context, R.drawable.ic_media_next, R.string.capsule_media_next, ACTION_NEXT, 3))
            .setStyle(
                Notification.MediaStyle()
                    .setMediaSession(session.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2),
            )
            .build()

        try {
            nm.notify(MEDIA_NOTIFICATION_ID, notif)
            DebugLog.log("Media", "proxy MediaStyle active")
        } catch (e: RuntimeException) {
            DebugLog.log("Media", "proxy notify failed: ${e.javaClass.simpleName}")
        }
    }

    @Suppress("DEPRECATION")
    private fun ensureProxySession(context: Context): MediaSession {
        proxySession?.let { return it }
        return MediaSession(context, PROXY_SESSION_TAG).apply {
            setFlags(MediaSession.FLAG_HANDLES_MEDIA_BUTTONS or MediaSession.FLAG_HANDLES_TRANSPORT_CONTROLS)
            setPlaybackToLocal(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build(),
            )
            setCallback(proxyCallback, main)
            proxySession = this
        }
    }

    private fun hideProxy(context: Context, releaseSession: Boolean) {
        val hadActive = activeProxyPkg != null || proxySession?.isActive == true
        activeProxyPkg = null
        lastProxyHash = 0
        if (hadActive) {
            try {
                context.getSystemService(NotificationManager::class.java).cancel(MEDIA_NOTIFICATION_ID)
            } catch (_: RuntimeException) {
            }
        }
        val session = proxySession
        if (session != null) {
            try {
                if (session.isActive) {
                    session.setPlaybackState(
                        PlaybackState.Builder()
                            .setState(PlaybackState.STATE_PAUSED, 0L, 0f)
                            .build(),
                    )
                    session.isActive = false
                }
                if (releaseSession) {
                    session.release()
                    proxySession = null
                }
            } catch (_: RuntimeException) {
            }
        }
    }

    private fun buildAction(
        context: Context,
        iconRes: Int,
        titleRes: Int,
        action: String,
        requestCode: Int,
    ): Notification.Action {
        val intent = Intent(context, MediaActionReceiver::class.java).setAction(action)
        val pi = PendingIntent.getBroadcast(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Action.Builder(
            Icon.createWithResource(context, iconRes),
            context.getString(titleRes),
            pi,
        ).build()
    }

    private fun ensureMediaChannel(context: Context, nm: NotificationManager) {
        if (nm.getNotificationChannel(MEDIA_CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            MEDIA_CHANNEL_ID,
            context.getString(R.string.capsule_media_channel),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    private fun metaText(meta: MediaMetadata?, key: String): String =
        meta?.getText(key)?.toString().orEmpty().trim()

    private fun metaBitmap(meta: MediaMetadata?, key: String): Bitmap? = try {
        meta?.getBitmap(key)
    } catch (_: RuntimeException) {
        null
    }
}
