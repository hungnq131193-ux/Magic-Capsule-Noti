package com.horigin.app.grip

import android.app.Notification
import android.app.PendingIntent
import android.content.ComponentName
import android.media.AudioManager
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.telecom.TelecomManager
import android.view.KeyCharacterMap
import android.view.KeyEvent
import com.horigin.app.R
import com.horigin.app.capsule.CapsuleMirror
import com.horigin.app.capsule.CardPresenter
import com.horigin.app.capsule.NotifReader
import com.horigin.app.core.AppSettings
import com.horigin.app.core.Lang
import com.horigin.app.core.PermissionChecker
import com.horigin.app.overlay.CallButtons
import com.horigin.app.overlay.DropCard
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Shows [CallButtons] while a call rings (phone, Zalo, Messenger, Telegram...) and passes a press on to the call
 * notification's own button. Without the Phone permission: MagicOS refuses it to sideloaded apps. A dialer that offers
 * no buttons gets the key of a wired headset instead: press = answer, long press = decline. Main thread only.
 *
 * [awake] is 0 while the screen is off and goes up each time it lights or is unlocked.
 */
internal class CallWatch(
    private val service: NotificationListenerService,
    private val scope: CoroutineScope,
    private val awake: StateFlow<Int>,
) {
    private var job: Job? = null
    private var lateRing: Job? = null
    private var on = false

    private var dialer: String? = null
    private val audio = service.getSystemService(AudioManager::class.java)
    private var modeListener: AudioManager.OnModeChangedListener? = null
    private val sessions = service.getSystemService(MediaSessionManager::class.java)
    private val sessionListener = MediaSessionManager.OnActiveSessionsChangedListener { onSessions(it.orEmpty()) }

    /** The phone has a call, whatever its state, and whether that call was already talking or dialing. */
    private var phoneCall = false
    private var talked = false

    fun start() {
        stop()
        job = scope.launch {
            AppSettings.awaitLoaded()
            launch { AppSettings.state.map { it.gripEnabled }.distinctUntilChanged().collect { if (it) arm() else disarm() } }
            // The phone reports only a change of hand, so it is listened to before a call: with the screen lit and
            // unlocked, and not at all when the side is fixed.
            launch {
                combine(AppSettings.state, awake) { s, lit ->
                    s.gripEnabled && s.gripMode == GripRules.AUTO && lit > 0 && CapsuleMirror.isScreenUsable(service)
                }.distinctUntilChanged().collect { if (it) GripSense.use(service, this@CallWatch) else rest() }
            }
            launch {
                GripSense.reading.collect { CallButtons.rememberSide(it.hand) }
            }
        }
    }

    fun stop() {
        job?.cancel()
        job = null
        disarm()
        rest()
    }

    private fun arm() {
        if (on) return
        on = true
        dialer = service.getSystemService(TelecomManager::class.java)?.defaultDialerPackage
        if (Build.VERSION.SDK_INT >= 31) {
            modeListener = AudioManager.OnModeChangedListener(::onMode).also { audio.addOnModeChangedListener(service.mainExecutor, it) }
        }
        try {
            val me = ComponentName(service, service.javaClass)
            sessions.addOnActiveSessionsChangedListener(sessionListener, me, Handler(Looper.getMainLooper()))
            onSessions(sessions.getActiveSessions(me))
        } catch (e: SecurityException) {
            note(Lang.pick("không đọc được phiên cuộc gọi", "call session not readable") + ": $e")
        }
        // A call may be ringing already.
        val now = try {
            service.activeNotifications
        } catch (_: RuntimeException) {
            null
        }
        now?.forEach(::posted)
    }

    private fun disarm() {
        if (!on) return
        on = false
        lateRing?.cancel()
        if (Build.VERSION.SDK_INT >= 31) modeListener?.let(audio::removeOnModeChangedListener)
        modeListener = null
        sessions.removeOnActiveSessionsChangedListener(sessionListener)
        phoneCall = false
        talked = false
        CallButtons.hide()
    }

    /** Stops listening to the hand and keeps the last side for the next start of the app. */
    private fun rest() {
        GripSense.release(service, this)
        val side = CallButtons.lastSide ?: return
        if (side != AppSettings.state.value.gripSide) AppSettings.edit { copy(gripSide = side) }
    }

    fun posted(sbn: StatusBarNotification) {
        val n = sbn.notification
        if (!on || n == null || sbn.packageName == service.packageName) return
        val pkg = sbn.packageName
        val isDialer = isDialer(pkg)
        val key = if (isDialer) PHONE else sbn.key
        val isCall = n.category == Notification.CATEGORY_CALL
        val callType = n.extras.getInt(NotifReader.EXTRA_CALL_TYPE, 0)
        @Suppress("DEPRECATION")
        val fullScreen = n.fullScreenIntent
        // Nearly every notification ends here.
        if (!isDialer && !isCall && callType == 0 && fullScreen == null && CallButtons.showing != key) return

        val call = NotifReader.callActions(n)
        var ring = GripRules.ring(isCall, callType, call.answer != null, call.decline != null, call.hangUp != null, fullScreen != null)
        // The phone's own dialer may ring with a bare notification.
        if (ring == GripRules.Ring.NONE && isDialer && callType == 0 && call.labels.isEmpty() &&
            audio.mode == AudioManager.MODE_RINGTONE
        ) ring = GripRules.Ring.OPEN_ONLY
        // Taken on the app's own screen, while its notification still looks like ringing.
        if (ring == GripRules.Ring.OPEN_ONLY && audio.mode == AudioManager.MODE_IN_COMMUNICATION) ring = GripRules.Ring.NONE
        val what = "$pkg type=$callType [${call.labels.joinToString("|")}]"
        if (ring == GripRules.Ring.NONE) {
            // Answered: apps update the same notification. A dialer also has others (missed calls) while it rings.
            if (!isDialer || !ringing()) over(key)
            if (isCall || isDialer) note("$what: " + Lang.pick("không đổ chuông", "not ringing"))
            return
        }
        // A phone call keeps its buttons when an app calls at the same time.
        if (!isDialer && CallButtons.showing == PHONE) return
        if (isDialer) CallButtons.sameCall(key, sbn.key)
        // Also on the phone already, answered elsewhere: a button here could only hang up.
        if (CallButtons.isTaken(service, key) || CallButtons.isTaken(service, sbn.key) ||
            isDialer && audio.mode == AudioManager.MODE_IN_CALL
        ) {
            CallButtons.hide(key)
            return
        }
        val headset = isDialer && !GripRules.talking(audio.mode) && telecom() != null
        val open = if (call.answer == null && !headset) fullScreen ?: n.contentIntent ?: return else null
        val answer = call.answer ?: open
        val decline = call.decline
        val fresh = CallButtons.showing != key
        val shown = CallButtons.show(
            service, key, if (open != null) R.string.grip_open else R.string.grip_answer,
            answer = { if (answer != null) press(answer, answered = true, key, sbn.key) else headsetKey(decline = false) },
            decline = if (decline != null) ({ press(decline, answered = false, key, sbn.key) }) else if (headset) ({ headsetKey(decline = true) }) else null,
        )
        if (fresh) {
            note(
                "$what: shown=$shown late=${System.currentTimeMillis() - sbn.postTime}ms open=${open != null} " +
                    "decline=${decline != null} headset=$headset hand=${GripSense.reading.value.hand}",
            )
        }
    }

    fun removed(sbn: StatusBarNotification) {
        if (!on) return
        if (!isDialer(sbn.packageName)) over(sbn.key) else if (!ringing()) over(PHONE)
    }

    private fun over(key: String) {
        CallButtons.over(key)
    }

    private fun isDialer(pkg: String) = pkg == dialer || pkg.endsWith(".incallui") || pkg == TELECOM

    private fun ringing() = GripRules.ringing(audio.mode, audio.ringerMode, phoneCall, talked)

    /** On vibrate or silent the audio mode stays normal while it rings; only the system's call control tells. */
    private fun onSessions(active: List<MediaController>) {
        if (!on) return
        val up = active.any { it.packageName == TELECOM }
        if (up == phoneCall) return
        phoneCall = up
        talked = up && GripRules.talking(audio.mode)
        if (!up) CallButtons.forget(PHONE)
        if (ringing()) awaitButtons() else if (!up) over(PHONE)
    }

    private fun onMode(mode: Int) {
        if (!on) return
        lateRing?.cancel()
        note(Lang.pick("chế độ âm thanh", "audio mode") + ": $mode")
        if (phoneCall && GripRules.talking(mode)) talked = true
        if (!ringing()) {
            CallButtons.hide(PHONE)
            if (mode == AudioManager.MODE_IN_COMMUNICATION && CallButtons.openOnly) CallButtons.hide()
            return
        }
        awaitButtons()
    }

    /** It rings and no notification says so: the phone's dialer draws the call by itself. */
    private fun awaitButtons() {
        lateRing?.cancel()
        lateRing = scope.launch {
            delay(LATE_RING_MS)
            if (!ringing() || CallButtons.showing != null || CallButtons.isTaken(service, PHONE) || telecom() == null) return@launch
            val shown = CallButtons.show(service, PHONE, R.string.grip_answer, { headsetKey(decline = false) }, { headsetKey(decline = true) })
            note(Lang.pick("chuông không kèm thông báo", "ringing without a notification") + ": shown=$shown")
        }
    }

    /** The system's own control of a phone call; exists only during one. */
    private fun telecom(): MediaController? = try {
        sessions.getActiveSessions(ComponentName(service, service.javaClass)).firstOrNull { it.packageName == TELECOM }
    } catch (e: SecurityException) {
        note(Lang.pick("không đọc được phiên cuộc gọi", "call session not readable") + ": $e")
        null
    }

    private fun press(intent: PendingIntent, answered: Boolean, vararg keys: String) {
        val ok = DropCard.sendFrom(service, intent, null)
        note((if (answered) Lang.pick("đã bấm nghe", "pressed answer") else Lang.pick("đã bấm từ chối", "pressed decline")) + ": sent=$ok")
        done(ok, answered, *keys)
    }

    /** [ok] false: the buttons may come back with the next post. */
    private fun done(ok: Boolean, answered: Boolean, vararg keys: String) {
        val card = CardPresenter.current?.takeIf { it.incomingCall }?.key
        if (ok) CallButtons.taken(service, listOfNotNull(*keys, card), answered)
        hideCard()
    }

    private fun headsetKey(decline: Boolean) {
        val call = telecom()
        val t = SystemClock.uptimeMillis()
        // Once the call is on, the same key hangs up or mutes.
        val ok = if (call == null || GripRules.talking(audio.mode)) {
            false
        } else if (decline) {
            // No release after it: some phones would take that for a press.
            call.dispatchMediaButtonEvent(
                KeyEvent(
                    t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_HEADSETHOOK, 1, 0,
                    KeyCharacterMap.VIRTUAL_KEYBOARD, 0, KeyEvent.FLAG_LONG_PRESS,
                ),
            )
        } else {
            listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)
                .map { call.dispatchMediaButtonEvent(KeyEvent(t, t, it, KeyEvent.KEYCODE_HEADSETHOOK, 0)) }.all { it }
        }
        note((if (decline) Lang.pick("phím tai nghe từ chối", "headset key decline") else Lang.pick("phím tai nghe nghe máy", "headset key answer")) + ": $ok")
        done(ok, !decline, PHONE)
    }

    /** The glass banner of the same call. */
    private fun hideCard() {
        if (CardPresenter.current?.incomingCall == true) DropCard.hide()
    }

    companion object {
        private const val PHONE = "phone"
        private const val TELECOM = "com.android.server.telecom"
        private const val LATE_RING_MS = 600L
        private const val LOG_LINES = 15

        private val _log = MutableStateFlow<List<String>>(emptyList())

        /** The latest calls: app, button labels and what was done, never a caller or a text. Memory only. */
        val log: StateFlow<List<String>> = _log

        private fun note(line: String) {
            // A call that is on may be posted every second.
            if (_log.value.firstOrNull()?.endsWith("  $line") == true) return
            val time = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
            _log.update { (listOf("$time  $line") + it).take(LOG_LINES) }
        }
    }
}
