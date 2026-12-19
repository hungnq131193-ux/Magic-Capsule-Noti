package com.horigin.app.capsule

import android.app.Notification
import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSession
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.service.notification.StatusBarNotification
import androidx.core.os.BundleCompat
import com.horigin.app.core.AppSettings
import com.horigin.app.core.DebugLog
import com.horigin.app.sources.NotifListener

/**
 * Bridges active Android [MediaController] sessions (and `EXTRA_MEDIA_SESSION` notifications)
 * onto Magic Capsule whenever music/audio is playing, and removes the capsule when paused/stopped.
 *
 * Uses [NotifListener]'s `BIND_NOTIFICATION_LISTENER_SERVICE` grant — no extra permissions needed.
 */
object MediaCapsuleTracker {
    private const val STATE_BUFFERING = PlaybackState.STATE_BUFFERING

    private val main = Handler(Looper.getMainLooper())
    private var appContext: Context? = null
    private var manager: MediaSessionManager? = null
    private var listenerRegistered = false

    private val tracked = HashMap<MediaSession.Token, TrackedController>()

    private class TrackedController(
        val controller: MediaController,
        val callback: MediaController.Callback,
    )

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { list ->
        syncControllers(list)
    }

    fun start(listenerContext: Context) {
        val app = listenerContext.applicationContext
        appContext = app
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
    }

    /** Re-reads all active media sessions (e.g. when user toggles music or app selection). */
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
        if (list != null) syncControllers(list)
    }

    /** Fallback hook when a `MediaStyle` notification arrives directly in [NotifListener]. */
    fun onMediaNotification(context: Context, sbn: StatusBarNotification) {
        val app = context.applicationContext
        appContext = app
        val n = sbn.notification ?: return
        val token = try {
            BundleCompat.getParcelable(n.extras, Notification.EXTRA_MEDIA_SESSION, MediaSession.Token::class.java)
        } catch (_: RuntimeException) {
            null
        }
        if (token != null) {
            val existing = tracked[token]?.controller
            val controller = existing ?: try {
                MediaController(app, token).also { registerController(token, it) }
            } catch (_: RuntimeException) {
                null
            }
            if (controller != null) {
                evaluate(app, controller, sbn)
                return
            }
        }
        // Fallback for rare media players without a readable MediaSession.Token.
        val s = AppSettings.state.value
        if (!s.capsuleEnabled || !s.capsuleMusicEnabled) return
        if (!CapsulePolicy.isAppAllowed(sbn.packageName, app.packageName, s.capsuleAllApps, s.capsuleApps)) return
        if (!sbn.isOngoing) {
            CapsuleMirror.cancelMedia(app, sbn.packageName)
            return
        }
        val title = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
        val artist = n.extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty().trim()
        if (title.isNotEmpty() || artist.isNotEmpty()) {
            CapsuleMirror.postMedia(
                context = app,
                pkg = sbn.packageName,
                songTitle = title,
                artist = artist,
                artwork = null,
                sessionIntent = n.contentIntent,
                fallbackNotif = n,
            )
        }
    }

    private fun syncControllers(controllers: List<MediaController>?) {
        val app = appContext ?: return
        val list = controllers.orEmpty()
        val currentTokens = list.mapTo(HashSet()) { it.sessionToken }

        val removedPkgs = HashSet<String>()
        val it = tracked.entries.iterator()
        while (it.hasNext()) {
            val (token, entry) = it.next()
            if (token !in currentTokens) {
                removedPkgs.add(entry.controller.packageName)
                try {
                    entry.controller.unregisterCallback(entry.callback)
                } catch (_: RuntimeException) {
                }
                it.remove()
            }
        }

        for (controller in list) {
            val token = controller.sessionToken
            if (token !in tracked) {
                registerController(token, controller)
            }
            evaluate(app, controller, null)
        }

        val stillPlayingPkgs = tracked.values
            .filter { CapsulePolicy.isMediaPlaying(it.controller.playbackState?.state ?: 0) }
            .mapTo(HashSet()) { it.controller.packageName }
        for (pkg in removedPkgs) {
            if (pkg !in stillPlayingPkgs) {
                CapsuleMirror.cancelMedia(app, pkg)
            }
        }
    }

    private fun registerController(token: MediaSession.Token, controller: MediaController) {
        val callback = object : MediaController.Callback() {
            override fun onPlaybackStateChanged(state: PlaybackState?) {
                val app = appContext ?: return
                evaluate(app, controller, null)
            }

            override fun onMetadataChanged(metadata: MediaMetadata?) {
                val app = appContext ?: return
                evaluate(app, controller, null)
            }

            override fun onSessionDestroyed() {
                val app = appContext ?: return
                tracked.remove(token)?.let {
                    try {
                        it.controller.unregisterCallback(it.callback)
                    } catch (_: RuntimeException) {
                    }
                }
                val pkg = controller.packageName
                val anyOtherPlaying = tracked.values.any {
                    it.controller.packageName == pkg &&
                        CapsulePolicy.isMediaPlaying(it.controller.playbackState?.state ?: 0)
                }
                if (!anyOtherPlaying) CapsuleMirror.cancelMedia(app, pkg)
            }
        }
        try {
            controller.registerCallback(callback, main)
            tracked[token] = TrackedController(controller, callback)
        } catch (e: RuntimeException) {
            DebugLog.log("Media", "registerCallback failed: ${e.javaClass.simpleName}")
        }
    }

    private fun evaluate(context: Context, controller: MediaController, fallbackSbn: StatusBarNotification?) {
        val pkg = controller.packageName
        val s = AppSettings.state.value
        if (!s.capsuleEnabled || !s.capsuleMusicEnabled ||
            !CapsulePolicy.isAppAllowed(pkg, context.packageName, s.capsuleAllApps, s.capsuleApps)
        ) {
            CapsuleMirror.cancelMedia(context, pkg)
            return
        }

        val state = controller.playbackState?.state ?: PlaybackState.STATE_NONE
        if (CapsulePolicy.isMediaPlaying(state)) {
            val meta = controller.metadata
            val extras = fallbackSbn?.notification?.extras
            val song = metaText(meta, MediaMetadata.METADATA_KEY_TITLE)
                .ifEmpty { metaText(meta, MediaMetadata.METADATA_KEY_DISPLAY_TITLE) }
                .ifEmpty { extras?.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim() }
            val artist = metaText(meta, MediaMetadata.METADATA_KEY_ARTIST)
                .ifEmpty { metaText(meta, MediaMetadata.METADATA_KEY_ALBUM_ARTIST) }
                .ifEmpty { metaText(meta, MediaMetadata.METADATA_KEY_ALBUM) }
                .ifEmpty { metaText(meta, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) }
                .ifEmpty { extras?.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty().trim() }
            val art = metaBitmap(meta, MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: metaBitmap(meta, MediaMetadata.METADATA_KEY_ART)
                ?: metaBitmap(meta, MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            CapsuleMirror.postMedia(
                context = context,
                pkg = pkg,
                songTitle = song,
                artist = artist,
                artwork = art,
                sessionIntent = controller.sessionActivity ?: fallbackSbn?.notification?.contentIntent,
                fallbackNotif = fallbackSbn?.notification,
            )
            return
        }

        // Keep an already-visible music capsule during brief track-switch buffering.
        if (state == STATE_BUFFERING && CapsuleMirror.hasActiveMedia(pkg)) return

        val otherPlayingSamePkg = tracked.values.any {
            it.controller !== controller &&
                it.controller.packageName == pkg &&
                CapsulePolicy.isMediaPlaying(it.controller.playbackState?.state ?: 0)
        }
        if (!otherPlayingSamePkg) {
            CapsuleMirror.cancelMedia(context, pkg)
        }
    }

    private fun metaText(meta: MediaMetadata?, key: String): String =
        meta?.getText(key)?.toString().orEmpty().trim()

    private fun metaBitmap(meta: MediaMetadata?, key: String): Bitmap? = try {
        meta?.getBitmap(key)
    } catch (_: RuntimeException) {
        null
    }
}
