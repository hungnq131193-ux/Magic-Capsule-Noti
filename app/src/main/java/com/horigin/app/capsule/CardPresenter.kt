package com.horigin.app.capsule

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.os.SystemClock
import android.widget.Toast
import com.horigin.app.R
import com.horigin.app.core.AppSettings
import com.horigin.app.core.DebugLog
import com.horigin.app.core.Diag
import com.horigin.app.core.SettingsData
import com.horigin.app.overlay.CameraWatch
import com.horigin.app.overlay.DropCard
import com.horigin.app.overlay.DropModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Decides whether an event goes on the drop card and fills the card. The card lives beside the capsule, which
 * keeps weather, timers and codes. Main thread only.
 */
object CardPresenter {
    private const val CARD_REQUEST = CapsulePoster.CAPSULE_NOTIFICATION_ID + 1
    private const val CALL_CARD_HOLD_MS = 45_000L
    private const val CARD_LOG_LINES = 8

    /** Event on the card now; null when no card is up. */
    internal var current: CapsuleItem? = null
        private set

    /** When [current] was shown (`uptimeMillis`). */
    internal var shownAt = 0L
        private set

    /** Notifications whose glass banner the user manually swiped away so ongoing ticks do not pop it back. */
    internal val dismissed = HashSet<String>()

    private val _bannerOverCard = MutableStateFlow<Set<String>>(emptySet())

    /** `pkg|channel` of messages whose own banner may have covered the card since the app started. */
    val bannerOverCard: StateFlow<Set<String>> = _bannerOverCard

    private val _log = MutableStateFlow<List<String>>(emptyList())

    /** What happened to the latest messages (app name, delay or reason, never their text). Memory only. */
    val log: StateFlow<List<String>> = _log

    /** Source key, text and time of the last reply: apps post the chat again with that reply in it. */
    private var lastReply: Triple<String, String, Long>? = null

    /**
     * Puts a notification of a chosen app on the drop card. False = not one for the card, no permission, someone
     * is typing a reply, or the window failed; the capsule then shows it as before.
     */
    internal fun show(
        context: Context,
        item: CapsuleItem,
        s: SettingsData,
        isSample: Boolean,
        forcedHoldMs: Long?,
        fresh: Boolean,
        onOpened: () -> Unit,
        onGone: () -> Unit,
    ): Boolean {
        val isCall = item.style == CapsuleLook.Style.CALL
        val tryOut = isSample && (item.style == CapsuleLook.Style.MESSAGE || isCall)
        if (!tryOut && item.key in dismissed && current?.key != item.key) return false
        val fits = CapsulePolicy.fitsCard(isCall = isCall, isOwn = item.pkg == context.packageName && !tryOut, incomingCall = item.incomingCall)
        val landscape = DropCard.isLandscape(context)
        val cameraBusy = s.dropHideCamera && CameraWatch.busy
        if (!CapsulePolicy.goesOnCard(
                enabled = s.dropEnabled,
                fits = fits,
                isTest = tryOut,
                pkg = item.pkg,
                apps = s.dropApps,
                allApps = s.dropAllApps,
                blockedApps = s.dropBlockedApps,
                hideInLandscape = s.dropHideLandscape,
                isLandscape = landscape,
                cameraBusy = cameraBusy,
            )
        ) {
            if (s.dropEnabled && fits && s.dropHideLandscape && landscape) {
                note(context, s, item.app, context.getString(R.string.drop_log_landscape))
                if (tryOut) {
                    Toast.makeText(context.applicationContext, R.string.drop_landscape_muted_toast, Toast.LENGTH_SHORT).show()
                }
            } else if (s.dropEnabled && fits && cameraBusy) {
                note(context, s, item.app, context.getString(R.string.drop_log_camera))
                if (tryOut) {
                    Toast.makeText(context.applicationContext, R.string.drop_camera_muted_toast, Toast.LENGTH_SHORT).show()
                }
            } else if (fits) {
                note(context, s, item.app, context.getString(R.string.drop_log_not_picked))
            }
            return false
        }
        val now = SystemClock.uptimeMillis()
        val own = lastReply
        if (!isCall && own != null && CapsulePolicy.isOwnReply(item.key, item.text, now, own.first, own.second, own.third)) return true
        val app = context.applicationContext
        val tap = PendingIntent.getActivity(
            app,
            CARD_REQUEST,
            CapsulePoster.openAppIntent(app, item.pkg, item.contentIntent),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val reply = item.actions.firstOrNull { a -> a.remoteInputs.orEmpty().any { it.allowFreeFormInput } }
        val markRead = item.actions.firstOrNull {
            it !== reply && it.remoteInputs.isNullOrEmpty() && it.semanticAction != Notification.Action.SEMANTIC_ACTION_REPLY
        }
        // Per channel: an app can bring its banner back by making a new channel, which the user never switched off.
        val channelKey = "${item.pkg}|${item.channelId}"
        val bannerDone = CapsulePolicy.updateBannerDone(s.dropBannerDone, item.pkg, channelKey)
        if (item.couldPopBanner && bannerDone != s.dropBannerDone) {
            AppSettings.edit { copy(dropBannerDone = CapsulePolicy.updateBannerDone(dropBannerDone, item.pkg, channelKey)) }
        }
        val underBanner = fresh && item.couldPopBanner && channelKey !in bannerDone
        val holdMs = forcedHoldMs ?: if (item.incomingCall) CALL_CARD_HOLD_MS else (s.capsuleSeconds.coerceIn(3, 60) * 1000L)
        val shown = DropCard.show(
            app,
            DropModel(
                key = item.key,
                underBanner = underBanner,
                app = item.app,
                title = item.title,
                text = item.text,
                picture = item.largeIcon,
                badge = item.appLogo.takeIf { it !== item.largeIcon },
                reply = reply,
                markRead = markRead,
                holdMs = holdMs,
                onReplied = { lastReply = Triple(item.key, it, SystemClock.uptimeMillis()) },
                onOpen = {
                    if (!DropCard.sendFrom(app, item.contentIntent, null)) DropCard.sendFrom(app, tap, null)
                    onOpened()
                },
                onGone = {
                    if (current === item) {
                        current = null
                        onGone()
                    }
                },
                onUserDismiss = {
                    // Only live events tick on under one key; in a chat the same key brings the next message, or a new code.
                    if (!isSample && item.kind == CapsulePolicy.Kind.ONGOING && item.stamp != CapsuleLook.Stamp.OTP) {
                        dismissed.add(item.key)
                    }
                },
                isCall = item.incomingCall,
                answer = item.callAnswer,
                decline = item.callDecline,
            ),
        )
        if (shown) {
            current = item
            shownAt = SystemClock.uptimeMillis()
            // A live event says nothing about banners: couldPopBanner is only worked out for messages and calls.
            if (item.couldPopBanner || item.kind == CapsulePolicy.Kind.SHORT) {
                _bannerOverCard.value = CapsulePolicy.updateOverlaps(_bannerOverCard.value, channelKey, item.couldPopBanner)
            }
            if (fresh && item.sourcePostMs > 0L) {
                val late = (System.currentTimeMillis() - item.sourcePostMs).coerceAtLeast(0L)
                note(context, s, item.app, context.getString(if (underBanner) R.string.drop_log_low else R.string.drop_log_shown, late))
            }
            DebugLog.log("Drop", "${Diag.id(item.key)} shown mayBanner=${item.couldPopBanner}")
        } else if (isSample) {
            // The try-out must not look as if nothing had changed.
            Toast.makeText(app, app.getString(R.string.drop_error, DropCard.failure.value.orEmpty()), Toast.LENGTH_LONG).show()
        } else {
            note(context, s, item.app, context.getString(if (DropCard.typing) R.string.drop_log_typing else R.string.drop_log_failed))
        }
        return shown
    }

    internal fun note(context: Context, s: SettingsData, app: String, what: String) {
        if (!s.dropEnabled) return
        val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val name = app.ifEmpty { context.getString(R.string.capsule_hidden_title) }
        _log.value = (listOf("$time  $name: $what") + _log.value).take(CARD_LOG_LINES)
    }
}
