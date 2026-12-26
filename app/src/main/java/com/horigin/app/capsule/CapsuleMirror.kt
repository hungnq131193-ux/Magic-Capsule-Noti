package com.horigin.app.capsule

import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.horigin.app.R
import com.horigin.app.core.AppSettings
import com.horigin.app.core.DebugLog
import com.horigin.app.core.Diag
import com.horigin.app.core.FullContent
import com.horigin.app.core.PermissionChecker
import com.horigin.app.core.SettingsData
import com.horigin.app.overlay.DropCard
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Minimum gap between short-message posts; keeps bursts below Android's ~5 updates/s per-app limit. */
internal const val BURST_GAP_MS = 500L

/** How long a short message must wait so posts stay at least [BURST_GAP_MS] apart (0 = post now). */
internal fun burstDelayMs(nowMs: Long, lastNotifyAtMs: Long): Long = gapDelayMs(nowMs, lastNotifyAtMs, BURST_GAP_MS)

/** Time left until [gapMs] has passed since [lastMs] (0 = now). */
internal fun gapDelayMs(nowMs: Long, lastMs: Long, gapMs: Long): Long = (gapMs - (nowMs - lastMs)).coerceIn(0L, gapMs)

/**
 * Re-posts notifications of allowed apps into a single active ongoing notification slot of Magic Capsule Noti
 * carrying HONOR Magic Capsule data and/or Android 16+ Live Update metadata.
 *
 * Using a single promoted notification slot (`CAPSULE_NOTIFICATION_ID`) guarantees Android 16/17
 * and MagicOS never strip promotion from secondary notifications, preempts active media cleanly
 * when new messages arrive, and restores ongoing live activities or media once short alerts finish.
 *
 * This object only decides what is shown and for how long. Reading a source notification is in [NotifReader],
 * names and logos in [AppIdentity], the drop card in [CardPresenter], building the notification in [CapsulePoster].
 */
object CapsuleMirror {
    private const val TEST_KEY = "horigin:capsule_test"
    private const val TEST_HOLD_MS = 15_000L
    private const val CHECK_DELAY_MS = 800L
    private const val SHORT_DEDUP_WINDOW_MS = 1_200L
    private const val GROUP_CHILD_WINDOW_MS = 1_500L
    private const val FRESH_POST_WINDOW_MS = 5_000L
    private const val BANNER_REFRESH_DELAY_MS = 4_200L
    private const val LIVE_FRAME_STEP_MS = 1_150L
    private const val HALO_IDLE_TICK_MS = 1_800L
    private const val SUMMARY_KEY = "horigin:missed"

    /** Weather, lunar date and charging in turns: the lowest live event, anything else goes in front of it. */
    const val AMBIENT_KEY = "horigin:weather"
    const val FOOTBALL_KEY = "horigin:football"
    const val PRICE_KEY = "horigin:price"
    const val PIN_KEY = "horigin:pin"
    const val TIMER_KEY = "horigin:timer"
    private const val BRIEF_KEY = "horigin:brief"
    private const val BRIEF_HOLD_MS = 3_500L
    private const val OTP_DEFAULT_MIN = 3
    private const val OTP_MAX_MIN = 10

    /** Messages that arrive while the screen is off or locked wait this long at most. */
    private const val UNSEEN_TTL_MS = 10 * 60_000L

    private const val ONGOING_GAP_MS = 1_000L
    private const val READ_ENOUGH_MS = 4_000L

    private data class StampHash(val hash: Int, val atMs: Long)

    private val main = Handler(Looper.getMainLooper())

    /** Content fingerprint per source key so unchanged updates do not re-flash the capsule. */
    private val lastHash = HashMap<String, StampHash>()

    /** Timestamp of the latest non-summary child notification per `pkg|groupKey`. */
    private val recentGroupChildAt = HashMap<String, Long>()

    /** Tracks consecutive burst messages per `pkg|sender` within 30s for A2 Combo ×N badges. */
    private val comboTracker = CapsuleLook.ComboTracker()

    /** Active ongoing live activities (calls, timers, navigation, downloads) in arrival order. */
    private val ongoingByKey = LinkedHashMap<String, CapsuleItem>()

    /** Currently flashing short notification (preempts ongoing & media until its hold timer ends). */
    private var currentShort: CapsuleItem? = null

    /** Key currently rendered inside `CAPSULE_NOTIFICATION_ID`, or null when idle. */
    private var displayedKey: String? = null

    private var shortExpireRunnable: Runnable? = null

    /** Next subtitle line, or the re-post after a banner has slid away. */
    private var frameRunnable: Runnable? = null

    /** When [currentShort] first became visible (`uptimeMillis`). */
    private var shortShownAt = 0L

    /** Messages that arrived while the screen was off or locked, oldest first. */
    private val missed = LinkedHashMap<String, CapsuleItem>()

    /** Removals waiting for the source app to post the same notification again. */
    private val pendingRemovals = HashMap<String, Runnable>()

    /** Ongoing events the user swiped away; they stay away until the source ends them. */
    private val dismissedOngoing = HashSet<String>()

    private var pendingOngoingRunnable: Runnable? = null

    /** Delayed post of [currentShort] while a burst of messages is being merged. */
    private var pendingShortRunnable: Runnable? = null

    /** `SystemClock.uptimeMillis()` of the last successful capsule notify. */
    private var lastNotifyAt = 0L

    private val _status = MutableStateFlow("")
    val status: StateFlow<String> = _status

    private val _postedCount = MutableStateFlow(0)
    val postedCount: StateFlow<Int> = _postedCount

    fun onPosted(
        context: Context,
        sbn: StatusBarNotification,
        rankingMap: NotificationListenerService.RankingMap?,
    ) = runOnMain {
        val s = AppSettings.state.value
        if (!s.capsuleEnabled) {
            skip { "capsule switched off" }
            return@runOnMain
        }
        val n = sbn.notification ?: return@runOnMain
        val extras = n.extras

        // Leave media playback notifications completely to the phone's own native media capsule & shade player.
        if (extras.containsKey(Notification.EXTRA_MEDIA_SESSION) ||
            n.category == Notification.CATEGORY_TRANSPORT
        ) {
            return@runOnMain
        }

        val onCapsule = CapsulePolicy.isAppAllowed(
            pkg = sbn.packageName,
            selfPkg = context.packageName,
            allApps = s.capsuleAllApps,
            selectedApps = s.capsuleApps,
            blockedApps = s.capsuleBlockedApps,
        )
        val onDrop = CapsulePolicy.isDropAllowed(
            pkg = sbn.packageName,
            selfPkg = context.packageName,
            dropEnabled = s.dropEnabled,
            dropAllApps = s.dropAllApps,
            dropApps = s.dropApps,
            dropBlockedApps = s.dropBlockedApps,
        )
        val cardOnly = !onCapsule && onDrop
        if (!onCapsule && !cardOnly) {
            skip { "app not allowed" }
            return@runOnMain
        }

        val max = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0)
        val indeterminate = extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE, false)
        val hasProgress = max > 0 || indeterminate
        val hasChronometer = extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER, false)
        val countDown = extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN, false)
        val template = extras.getString(Notification.EXTRA_TEMPLATE)
        val callType = extras.getInt(NotifReader.EXTRA_CALL_TYPE, 0)
        @Suppress("DEPRECATION")
        val hasFullScreenIntent = n.fullScreenIntent != null

        val ranking = NotificationListenerService.Ranking()
        val importance = if (rankingMap != null && rankingMap.getRanking(sbn.key, ranking)) {
            ranking.importance
        } else {
            NotificationManager.IMPORTANCE_DEFAULT
        }

        val now = System.currentTimeMillis()
        val isFreshAlert = (now - sbn.postTime) <= FRESH_POST_WINDOW_MS
        val kind = CapsulePolicy.classifyNotification(
            isOngoing = sbn.isOngoing,
            shortEnabled = s.capsuleShortEnabled,
            ongoingEnabled = s.capsuleOngoingEnabled,
            importance = importance,
            hasProgress = hasProgress,
            hasChronometer = hasChronometer,
            category = n.category,
            template = template,
            callType = callType,
            hasFullScreenIntent = hasFullScreenIntent,
            isFreshAlert = isFreshAlert,
        )
        if (kind == CapsulePolicy.Kind.REJECT) {
            // The live event was replaced by something that is no capsule ("Downloaded", silent): its last state is over.
            ongoingByKey[sbn.key]?.let { if (!outlivesItsSource(it)) finishRemoval(context, sbn.key) }
            if (!sbn.isOngoing && s.dropEnabled) CardPresenter.note(context, s, AppIdentity.resolveAppLabel(context, sbn.packageName, n, sbn.user), context.getString(R.string.drop_log_off))
            skip { "kind rejected ongoing=${sbn.isOngoing} importance=$importance category=${n.category}" }
            return@runOnMain
        }
        if (kind == CapsulePolicy.Kind.ONGOING && sbn.key in dismissedOngoing) {
            skip { "dismissed by user" }
            return@runOnMain
        }

        val extracted = NotifReader.extractNotificationText(context, sbn.packageName, n, extras)
        if (CapsulePolicy.isSystemOverlayNotice(sbn.packageName, extracted.title, extracted.body)) {
            skip { "system overlay notice" }
            return@runOnMain
        }
        @Suppress("DEPRECATION")
        val hasCustomView = n.contentView != null || n.bigContentView != null || n.headsUpContentView != null
        val hasContent = extracted.title.isNotEmpty() || extracted.body.isNotEmpty()
        if (!hasContent && !hasProgress && !hasChronometer && !hasCustomView) {
            skip { "no content" }
            return@runOnMain
        }

        val isGroupSummary = (n.flags and Notification.FLAG_GROUP_SUMMARY) != 0
        val groupId = "${sbn.packageName}|${sbn.groupKey}"
        if (isGroupSummary) {
            val recentChild = (recentGroupChildAt[groupId]?.let { (now - it) < GROUP_CHILD_WINDOW_MS } == true) ||
                NotifReader.hasActiveNonSummaryChild(sbn)
            if (CapsulePolicy.shouldSkipGroupSummary(isGroupSummary = true, recentChildInGroup = recentChild, hasTextContent = hasContent)) {
                skip { "group summary" }
                return@runOnMain
            }
        } else if (hasContent) {
            if (recentGroupChildAt.size > 128) {
                recentGroupChildAt.entries.removeAll { (now - it.value) > 60_000L }
            }
            recentGroupChildAt[groupId] = now
        }

        val app = AppIdentity.resolveAppLabel(context, sbn.packageName, n, sbn.user)
        val hidden = CapsulePolicy.hiddenBy(
            userHides = s.capsuleHideText && kind == CapsulePolicy.Kind.SHORT,
            title = extracted.title,
            body = extracted.body,
            systemRedacted = NotifReader.redactedText,
        )
        val hide = hidden != CapsulePolicy.Hidden.NO
        val isMessage = n.category == Notification.CATEGORY_MESSAGE || extracted.isPerson
        val kindChip = CapsuleLook.kindChip(n.category, isMessage, n.number)
        val (resolvedTitle, resolvedBody) = if (hide) {
            app.ifEmpty { context.getString(R.string.capsule_hidden_title) } to context.getString(
                if (hidden == CapsulePolicy.Hidden.BY_SYSTEM) R.string.capsule_hidden_by_system else R.string.capsule_hidden_by_user,
            )
        } else {
            CapsulePolicy.resolveTextFields(
                app = app,
                title = extracted.title,
                body = extracted.body,
                fallbackNewNotif = kindChip,
            )
        }

        val style = CapsuleLook.styleFor(
            isShort = kind == CapsulePolicy.Kind.SHORT && callType !in 1..3 && n.category != Notification.CATEGORY_CALL,
            category = n.category,
            hasProgress = hasProgress,
            hasChronometer = hasChronometer,
            callType = callType,
        )
        val isCall = style == CapsuleLook.Style.CALL
        val call = if (isCall) NotifReader.callActions(n) else null
        val incomingCall = CapsulePolicy.isIncomingCall(
            isCall = isCall,
            callType = callType,
            hasChronometer = hasChronometer,
            hasAnswerAction = call?.answer != null,
            hasHangUpAction = call?.hangUp != null,
        )
        val stamp = if (hide || kind != CapsulePolicy.Kind.SHORT || isCall) {
            CapsuleLook.Stamp.NONE
        } else {
            CapsuleLook.detectStamp(extracted.title, extracted.body)
        }
        val rawProgress = extras.getInt(Notification.EXTRA_PROGRESS, 0).coerceIn(0, maxOf(max, 0))
        val synthDeliveryPct = if (stamp == CapsuleLook.Stamp.DELIVERY && max <= 0) {
            CapsuleLook.deliveryProgress(extracted.title, extracted.body)
        } else {
            0
        }
        val etaAtMs = if (hide) 0L else NotifReader.arrivalAt(now, sbn.postTime, n, hasChronometer, extracted)
        // A countdown is a live event: it waits behind new messages and comes back after them.
        // An OTP code stays on the capsule until it expires (only while someone is using the phone).
        val otpEndAt = if (stamp == CapsuleLook.Stamp.OTP && kind == CapsulePolicy.Kind.SHORT &&
            s.capsuleOngoingEnabled && isScreenUsable(context)
        ) {
            val minutes = (CapsuleLook.otpValidMinutes(extracted.body) ?: OTP_DEFAULT_MIN).coerceIn(1, OTP_MAX_MIN)
            sbn.postTime + minutes * 60_000L
        } else {
            0L
        }
        val itemKind = if (!cardOnly && (etaAtMs > 0L || otpEndAt > now) && s.capsuleOngoingEnabled) CapsulePolicy.Kind.ONGOING else kind
        val progress = if (synthDeliveryPct > 0) synthDeliveryPct else rawProgress
        val effMax = if (synthDeliveryPct > 0) 100 else maxOf(max, 0)

        val hash = listOf(
            resolvedTitle,
            resolvedBody,
            extracted.messageCount,
            progress,
            effMax,
            indeterminate,
            hasChronometer,
            callType,
            incomingCall,
            if (kind == CapsulePolicy.Kind.ONGOING) n.`when` else 0L,
            etaAtMs / 60_000L,
        ).hashCode()
        // The same notification is back, so the removal it was waiting for is void.
        pendingRemovals.remove(sbn.key)?.let { main.removeCallbacks(it) }
        val prev = lastHash[sbn.key]
        if (sbn.key in dismissedOngoing) {
            val liveAgain = itemKind == CapsulePolicy.Kind.ONGOING && stamp != CapsuleLook.Stamp.OTP
            if (CapsulePolicy.staysDismissed(liveAgain, sameContent = prev?.hash == hash)) {
                skip { "dismissed by user" }
                return@runOnMain
            }
            dismissedOngoing.remove(sbn.key)
        }
        if (prev != null && prev.hash == hash) {
            if (kind == CapsulePolicy.Kind.ONGOING || (now - prev.atMs) < SHORT_DEDUP_WINDOW_MS) {
                // The wait for its own end was voided a few lines up.
                ongoingByKey[sbn.key]?.let { scheduleEnd(context, it) }
                skip { "unchanged" }
                return@runOnMain
            }
        }
        lastHash[sbn.key] = StampHash(hash, now)
        if (hidden == CapsulePolicy.Hidden.BY_SYSTEM) FullContent.noteHidden(context)

        val comboKey = "${sbn.packageName}|${if (isMessage) CapsuleLook.shortName(resolvedTitle) else resolvedTitle.take(16)}"
        val combo = if (kind == CapsulePolicy.Kind.SHORT) comboTracker.record(comboKey, now) else 1
        val comboHead = if (combo >= 2) {
            listOf(CapsuleLook.comboChip(combo, resolvedTitle, person = isMessage, hidden = hide))
        } else {
            emptyList()
        }
        val baseChips = if (hide) {
            CapsuleLook.messageFrames(resolvedTitle, "", person = false) + kindChip
        } else {
            CapsuleLook.messageFrames(resolvedTitle, resolvedBody, person = isMessage)
        }
        // Pictures only for what is really shown: decoding them for every unchanged post cost battery.
        val (appLogo, accent) = AppIdentity.resolveAppLogoAndAccent(context, sbn.packageName, n, sbn.user)
        val sourceLarge = AppIdentity.iconToBitmap(context, n.getLargeIcon()) ?: NotifReader.senderPicture(context, extras)
        val largeIcon = if (hide) appLogo else sourceLarge?.let(AppIdentity::roundIfOpaqueSquare) ?: appLogo
        @Suppress("DEPRECATION")
        val primaryIntent = n.contentIntent ?: n.fullScreenIntent
        val item = CapsuleItem(
            key = sbn.key,
            pkg = sbn.packageName,
            app = app.ifEmpty { resolvedTitle },
            title = resolvedTitle,
            text = resolvedBody,
            appLogo = appLogo,
            largeIcon = largeIcon,
            contentIntent = primaryIntent,
            kind = itemKind,
            progress = progress,
            progressMax = effMax,
            indeterminate = indeterminate,
            hasChronometer = hasChronometer,
            countDown = countDown,
            whenMs = n.`when`,
            couldPopBanner = (kind == CapsulePolicy.Kind.SHORT || incomingCall) &&
                CapsulePolicy.shouldSchedulePostBannerRefresh(importance, hasFullScreenIntent),
            channelId = n.channelId.orEmpty(),
            style = style,
            stamp = stamp,
            combo = combo,
            accent = accent,
            art = CapsuleArt.forStyle(style, appLogo, sourceLarge.takeIf { !hide }, accent, progress, effMax, indeterminate),
            // The one case CapsulePoster uses it in.
            monoIcon = if (s.capsuleRich || HonorCapsule.available()) null else AppIdentity.iconToBitmap(context, n.smallIcon),
            chips = (comboHead + baseChips).filter { it.isNotEmpty() },
            textHidden = hide,
            etaAtMs = etaAtMs,
            endAtMs = if (etaAtMs > 0L) etaAtMs + NotifReader.ETA_GRACE_MS else otpEndAt.coerceAtLeast(0L),
            pinnedChip = if (otpEndAt > now) {
                (comboHead + baseChips).firstOrNull { c -> c.any(Char::isDigit) }
            } else {
                null
            },
            actions = if (kind == CapsulePolicy.Kind.SHORT && !isCall) NotifReader.sourceActions(n) else emptyList(),
            sourcePostMs = sbn.postTime,
            cardOnly = cardOnly,
            incomingCall = incomingCall,
            callAnswer = call?.answer,
            callDecline = call?.decline ?: call?.hangUp,
        )
        presentItem(context, item, s)
    }

    /**
     * Restores ongoing activities. With [missedSinceMs] it also shows messages that were posted
     * after that time, while the listener was disconnected.
     */
    fun reconcileOngoing(
        context: Context,
        activeList: Array<StatusBarNotification>,
        rankingMap: NotificationListenerService.RankingMap?,
        missedSinceMs: Long? = null,
    ) = runOnMain {
        val s = AppSettings.state.value
        if (!s.capsuleEnabled) return@runOnMain
        val now = System.currentTimeMillis()
        for (sbn in activeList) {
            if (sbn.packageName == context.packageName) continue
            val n = sbn.notification ?: continue
            val isMedia = n.extras.containsKey(Notification.EXTRA_MEDIA_SESSION) ||
                n.category == Notification.CATEGORY_TRANSPORT
            if (isMedia) continue
            if ((sbn.isOngoing && s.capsuleOngoingEnabled) ||
                (missedSinceMs != null && CapsulePolicy.shouldReplayShort(now, sbn.postTime, missedSinceMs))
            ) {
                onPosted(context, sbn, rankingMap)
            }
        }
        // Left behind by a process the system killed: nothing here would ever remove it.
        if (displayedKey == null && currentShort == null) {
            CapsulePoster.cancel(context)
        }
    }

    fun onRemoved(context: Context, sbn: StatusBarNotification, reason: Int) = runOnMain {
        if (sbn.packageName == context.packageName) {
            DebugLog.log("Gone") { "own id=${sbn.id} reason=$reason showing=${displayedKey?.let(Diag::id)}" }
            // REASON_CLICK / REASON_CANCEL / REASON_CANCEL_ALL: the user is done with this capsule.
            if (sbn.id == CapsulePoster.CAPSULE_NOTIFICATION_ID && reason in 1..3) dismissShown(context)
            return@runOnMain
        }
        val key = sbn.key
        val onCard = CardPresenter.current?.key == key
        val isShort = currentShort?.key == key || key in missed || onCard
        if (!isShort && key !in ongoingByKey && key !in dismissedOngoing && displayedKey != key) {
            lastHash.remove(key)
            CardPresenter.dismissed.remove(key)
            return@runOnMain
        }
        val shownMs = when {
            onCard -> SystemClock.uptimeMillis() - CardPresenter.shownAt
            currentShort?.key == key -> SystemClock.uptimeMillis() - shortShownAt
            else -> Long.MAX_VALUE / 2
        }
        val delayMs = CapsulePolicy.removalDelayMs(reason, shownMs, isShort)
        DebugLog.log("Capsule") { "${Diag.id(key)} source removed reason=$reason wait=${delayMs}ms" }
        pendingRemovals.remove(key)?.let { main.removeCallbacks(it) }
        if (delayMs == 0L) {
            finishRemoval(context, key)
        } else {
            val task = Runnable {
                pendingRemovals.remove(key)
                finishRemoval(context, key)
            }
            pendingRemovals[key] = task
            main.postDelayed(task, delayMs)
        }
    }

    /** A code stays until it expires, even after the next message of the same chat has replaced its notification. */
    private fun outlivesItsSource(item: CapsuleItem): Boolean =
        CapsulePolicy.outlivesItsSource(item.stamp == CapsuleLook.Stamp.OTP, item.endAtMs, System.currentTimeMillis())

    /** Ends a code or countdown on time. Call it again whenever its entry in [pendingRemovals] was voided. */
    private fun scheduleEnd(context: Context, item: CapsuleItem) {
        if (item.endAtMs <= 0L) return
        val key = item.key
        pendingRemovals.remove(key)?.let { main.removeCallbacks(it) }
        val task = Runnable {
            pendingRemovals.remove(key)
            if (ongoingByKey[key] !== item) return@Runnable
            // A newer message of the same chat may be on screen right now; only the old code goes.
            val newer = currentShort?.key == key || CardPresenter.current?.let { it.key == key && it !== item } == true
            if (newer) ongoingByKey.remove(key) else finishRemoval(context, key)
        }
        pendingRemovals[key] = task
        main.postDelayed(task, (item.endAtMs - System.currentTimeMillis()).coerceAtLeast(0L))
    }

    /**
     * Handler timers stand still while the phone sleeps, so a code can be long expired at the next unlock although its
     * own timer has not fired; the system has already taken its capsule away.
     */
    private fun dropExpired(context: Context) {
        val now = System.currentTimeMillis()
        val over = ongoingByKey.values.filter { it.isOver(now) }.map { it.key }
        if (over.isEmpty()) return
        for (key in over) {
            pendingRemovals.remove(key)?.let { main.removeCallbacks(it) }
            ongoingByKey.remove(key)
            lastHash.remove(key)
        }
        if (currentShort == null) restoreNextOrClear(context)
    }

    private fun finishRemoval(context: Context, key: String) {
        lastHash.remove(key)
        missed.remove(key)
        dismissedOngoing.remove(key)
        CardPresenter.dismissed.remove(key)
        // A half-written reply outlives its notification.
        if (CardPresenter.current?.key == key && !DropCard.typing) DropCard.hide()
        val removedOngoing = ongoingByKey.remove(key) != null
        if (currentShort?.key == key) {
            cancelShortTimers()
            currentShort = null
            restoreNextOrClear(context)
        } else if (currentShort == null && (removedOngoing || displayedKey == key)) {
            restoreNextOrClear(context)
        }
    }

    /** The user swiped the capsule away or opened it: do not bring the same event back. */
    private fun dismissShown(context: Context) {
        if (currentShort != null) {
            cancelShortTimers()
            currentShort = null
            missed.clear()
        } else {
            val key = displayedKey ?: return
            if (ongoingByKey.remove(key) != null) dismissedOngoing.add(key)
            // Swiping a pin away unpins it for good.
            if (key == PIN_KEY) {
                dismissedOngoing.remove(key)
                AppSettings.edit { copy(pinnedNote = "") }
            }
        }
        restoreNextOrClear(context)
    }

    /** A message capsule was tapped and its app is opening. */
    fun onOpened(context: Context) = runOnMain {
        if (CardPresenter.current != null && CardPresenter.current?.key == currentShort?.key && !DropCard.typing) DropCard.hide()
        if (currentShort != null) dismissShown(context)
    }

    /** Re-renders the active capsule immediately when visual preferences change. */
    fun onLookChanged(context: Context) = runOnMain {
        val s = AppSettings.state.value
        if (!s.capsuleEnabled || !s.dropEnabled || (s.dropHideLandscape && DropCard.isLandscape(context))) {
            DropCard.hide()
        }
        if (!s.capsuleEnabled) {
            CapsulePoster.cancel(context)
            return@runOnMain
        }
        val short = currentShort
        if (short != null) {
            val elapsed = (SystemClock.uptimeMillis() - shortShownAt).coerceAtLeast(0L)
            val leftMs = ((s.capsuleSeconds.coerceIn(3, 60) * 1000L) - elapsed).coerceAtLeast(1_500L)
            notifyCapsule(context, short, s, holdMs = leftMs, countAsNewPost = false)
        } else {
            restoreNextOrClear(context)
        }
    }

    /** Screen went off: keep an unread message for later instead of letting its time run out. */
    fun onScreenOff(context: Context) = runOnMain {
        CardPresenter.current?.let { card ->
            val unread = SystemClock.uptimeMillis() - CardPresenter.shownAt < READ_ENOUGH_MS
            if (unread && card.kind == CapsulePolicy.Kind.SHORT && card.key != TEST_KEY && card.key != SUMMARY_KEY) missed[card.key] = card
            DropCard.hide(animated = false)
        }
        val item = currentShort ?: return@runOnMain
        if (item.key == TEST_KEY || item.key == BRIEF_KEY) return@runOnMain
        val shownMs = SystemClock.uptimeMillis() - shortShownAt
        if (shownMs < READ_ENOUGH_MS && item.key != SUMMARY_KEY) missed[item.key] = item else lastHash.remove(item.key)
        cancelShortTimers()
        currentShort = null
        restoreNextOrClear(context)
    }

    /**
     * A live item of this app itself (weather, score, pin, timer): waits behind messages and comes back after them.
     * [countdownTo] lets the system count down on the chip; [endAtMs] ends it by itself. Unchanged = no re-post.
     */
    fun showStatus(
        context: Context,
        key: String,
        emoji: String,
        title: String,
        text: String,
        chip: String?,
        countdownTo: Long = 0L,
        endAtMs: Long = 0L,
        timer: Boolean = false,
        /** The user asked for it just now, so an earlier swipe no longer keeps it away. */
        revive: Boolean = false,
    ) = runOnMain {
        val s = AppSettings.state.value
        if (revive) dismissedOngoing.remove(key)
        if (!s.capsuleEnabled || key in dismissedOngoing) return@runOnMain
        val prev = ongoingByKey[key]
        if (prev != null && prev.title == title && prev.text == text && prev.pinnedChip == chip &&
            prev.etaAtMs == countdownTo && prev.endAtMs == endAtMs
        ) {
            return@runOnMain
        }
        val item = OwnItems.status(
            context, key, emoji, title, text, chip, CapsulePolicy.Kind.ONGOING,
            style = if (timer) CapsuleLook.Style.TIMER else CapsuleLook.Style.PLAIN, etaAtMs = countdownTo, endAtMs = endAtMs,
        )
        presentItem(context, item, s)
    }

    /** [resting] = it comes back by itself, so if the user has swiped it away it stays away. */
    fun clearStatus(context: Context, key: String, resting: Boolean = false) = runOnMain {
        if (!resting) dismissedOngoing.remove(key)
        pendingRemovals.remove(key)?.let { main.removeCallbacks(it) }
        when {
            ongoingByKey.remove(key) != null -> if (currentShort == null) restoreNextOrClear(context)
            // A fresh process after MagicOS killed the app: the old capsule may still be up.
            displayedKey == null && currentShort == null && ongoingByKey.isEmpty() ->
                CapsulePoster.cancel(context)
        }
    }

    /**
     * A few seconds of status on the capsule (Do Not Disturb, charger plugged in), only while the phone is in use.
     * [polite] = not while a message is on the capsule.
     */
    fun showBrief(
        context: Context,
        emoji: String,
        text: String,
        details: String = "",
        chip: String? = text,
        holdMs: Long = BRIEF_HOLD_MS,
        polite: Boolean = false,
        delayMs: Long = 0L,
    ) {
        val app = context.applicationContext
        val show = {
            val s = AppSettings.state.value
            if (s.capsuleEnabled && isScreenUsable(app) && !(polite && currentShort != null && currentShort?.key != BRIEF_KEY)) {
                val item = OwnItems.status(app, BRIEF_KEY, emoji, text, details, chip, CapsulePolicy.Kind.SHORT)
                presentItem(app, item, s, forcedHoldMs = holdMs)
            }
        }
        if (delayMs > 0L) main.postDelayed(show, delayMs) else runOnMain { show() }
    }

    /** Screen is on and unlocked: show what arrived meanwhile, for its full time. */
    fun onScreenUsable(context: Context) = runOnMain {
        // Swiped-away weather comes back with the next unlock.
        dismissedOngoing.remove(AMBIENT_KEY)
        dropExpired(context)
        if (missed.isEmpty()) return@runOnMain
        val oldest = System.currentTimeMillis() - UNSEEN_TTL_MS
        val items = missed.values.filter { it.postedAtMs >= oldest }
        missed.clear()
        val s = AppSettings.state.value
        if (items.isEmpty() || !s.capsuleEnabled || !s.capsuleShortEnabled) return@runOnMain
        cancelShortTimers()
        cancelPendingOngoing()
        val item = if (items.size == 1) items[0] else OwnItems.summary(context, SUMMARY_KEY, items)
        if (showOnCard(context, item, s, forcedHoldMs = null, fresh = false) && CardPresenter.current !== item) return@runOnMain
        if (item.cardOnly) return@runOnMain
        currentShort = item
        postShort(context, item, s, forcedHoldMs = null, replay = true)
        DebugLog.log("Capsule") { "replayed ${items.size} after unlock" }
    }

    /** Removes every capsule posted by this app (used when Magic Capsule is switched off). */
    fun clearAll(context: Context) = runOnMain {
        DropCard.hide()
        cancelShortTimers()
        currentShort = null
        missed.clear()
        pendingRemovals.values.forEach { main.removeCallbacks(it) }
        pendingRemovals.clear()
        dismissedOngoing.clear()
        CardPresenter.dismissed.clear()
        cancelPendingOngoing()
        ongoingByKey.clear()
        displayedKey = null
        lastHash.clear()
        recentGroupChildAt.clear()
        comboTracker.clear()
        CapsulePoster.cancel(context)
    }

    /** Cancels capsules belonging to apps that are no longer allowed. */
    fun pruneApps(
        context: Context,
        allApps: Boolean,
        allowedApps: Set<String>,
        blockedApps: Set<String> = emptySet(),
    ) = runOnMain {
        val selfPkg = context.packageName
        val it = ongoingByKey.entries.iterator()
        while (it.hasNext()) {
            val (key, item) = it.next()
            // Weather, score, pin and timer belong to no app in the list.
            if (item.pkg != selfPkg && !CapsulePolicy.isAppAllowed(item.pkg, selfPkg, allApps, allowedApps, blockedApps)) {
                lastHash.remove(key)
                it.remove()
            }
        }
        val s = AppSettings.state.value
        missed.values.removeAll {
            !CapsulePolicy.isAppAllowed(it.pkg, selfPkg, allApps, allowedApps, blockedApps) &&
                !(it.cardOnly && CapsulePolicy.isDropAllowed(it.pkg, selfPkg, s.dropEnabled, s.dropAllApps, s.dropApps, s.dropBlockedApps))
        }
        val card = CardPresenter.current
        if (card != null && card.key != TEST_KEY &&
            !CapsulePolicy.isAppAllowed(card.pkg, selfPkg, allApps, allowedApps, blockedApps) &&
            !CapsulePolicy.isDropAllowed(card.pkg, selfPkg, s.dropEnabled, s.dropAllApps, s.dropApps, s.dropBlockedApps)
        ) {
            DropCard.hide()
        }
        val short = currentShort
        if (short != null && short.pkg != selfPkg &&
            !CapsulePolicy.isAppAllowed(short.pkg, selfPkg, allApps, allowedApps, blockedApps)
        ) {
            cancelShortTimers()
            lastHash.remove(short.key)
            currentShort = null
        }
        if (currentShort == null) {
            restoreNextOrClear(context)
        }
    }

    /** Hides an active drop card if its source app was just removed from the drop card's app scope. */
    fun pruneDropApps(
        context: Context,
        dropEnabled: Boolean,
        dropAllApps: Boolean,
        dropApps: Set<String>,
        dropBlockedApps: Set<String> = emptySet(),
    ) = runOnMain {
        val card = CardPresenter.current ?: return@runOnMain
        if (card.key != TEST_KEY &&
            !CapsulePolicy.isDropAllowed(card.pkg, context.packageName, dropEnabled, dropAllApps, dropApps, dropBlockedApps)
        ) {
            DropCard.hide()
        }
    }

    /** Cancels active capsules of a specific kind when toggled off. */
    fun clearByKind(
        context: Context,
        ongoing: Boolean = false,
        short: Boolean = false,
    ) = runOnMain {
        if (ongoing) {
            for (key in ongoingByKey.keys) {
                lastHash.remove(key)
                CardPresenter.dismissed.remove(key)
            }
            ongoingByKey.clear()
        }
        if (short) {
            DropCard.hide()
            currentShort?.let { lastHash.remove(it.key) }
            cancelShortTimers()
            currentShort = null
            missed.clear()
        }
        if (short || ongoing) {
            if (currentShort == null) restoreNextOrClear(context)
        }
    }

    /** Posts a sample of [style] from Magic Capsule Noti itself, whatever app list is chosen. */
    fun sendTest(context: Context, style: CapsuleLook.Style, delayMs: Long) {
        val app = context.applicationContext
        main.postDelayed({
            if (PermissionChecker.canPostNotifications(app)) {
                val s = AppSettings.state.value
                presentItem(app, OwnItems.sample(app, TEST_KEY, style, s), s, forcedHoldMs = TEST_HOLD_MS)
            } else {
                _status.value = stampLine(app.getString(R.string.capsule_diag_no_post))
            }
        }, delayMs)
    }

    private fun presentItem(
        context: Context,
        item: CapsuleItem,
        s: SettingsData,
        forcedHoldMs: Long? = null,
    ) {
        if (item.kind == CapsulePolicy.Kind.ONGOING) {
            // Once an incoming call is answered and turns into an ongoing timer, dismiss its ringing banner.
            if (item.style == CapsuleLook.Style.CALL && !item.incomingCall &&
                (CardPresenter.current?.key == item.key || (CardPresenter.current?.pkg == item.pkg && CardPresenter.current?.style == CapsuleLook.Style.CALL))
            ) {
                DropCard.hide()
            }
            if (item.cardOnly) {
                if (isScreenUsable(context)) showOnCard(context, item, s, forcedHoldMs)
                return
            }
            val live = ongoingByKey.put(item.key, item) != null
            if ((item.incomingCall || CapsulePolicy.liveAlsoOnCard(live, item.stamp == CapsuleLook.Stamp.OTP)) &&
                isScreenUsable(context)
            ) {
                showOnCard(context, item, s, forcedHoldMs)
            }
            scheduleEnd(context, item)
            if (currentShort != null) return
            // Two live events must not take turns on the capsule; the more important one stays.
            if (topOngoing()?.key != item.key) return
            val waitMs = if (displayedKey == item.key) {
                gapDelayMs(SystemClock.uptimeMillis(), lastNotifyAt, ONGOING_GAP_MS)
            } else {
                0L
            }
            cancelPendingOngoing()
            if (waitMs == 0L) {
                notifyCapsule(context, item, s, holdMs = null)
            } else {
                val task = Runnable {
                    pendingOngoingRunnable = null
                    val latest = ongoingByKey[item.key]
                    if (latest != null && currentShort == null && displayedKey == item.key) {
                        notifyCapsule(context, latest, AppSettings.state.value, holdMs = null, countAsNewPost = false)
                    }
                }
                pendingOngoingRunnable = task
                main.postDelayed(task, waitMs)
            }
            return
        }

        // This message took the place of a live event of the same source ("90%" became "Downloaded").
        val replaced = ongoingByKey[item.key]
        if (replaced != null) {
            if (outlivesItsSource(replaced)) scheduleEnd(context, replaced) else ongoingByKey.remove(item.key)
        }

        if (forcedHoldMs == null && !isScreenUsable(context)) {
            // Nobody is looking: wait for the unlock and leave the capsule to calls and music.
            missed.remove(item.key)
            missed[item.key] = item
            CardPresenter.note(context, s, item.app, context.getString(R.string.drop_log_locked))
            DebugLog.log("Capsule") { "${Diag.id(item.key)} screen not in use, waiting=${missed.size}" }
            if (replaced != null && currentShort == null) restoreNextOrClear(context)
            return
        }

        // Short notification: preempts any ongoing activity or media playback immediately.
        missed.clear()
        // The card comes on top of the capsule, not instead of it; the user's own reply shows on neither.
        val ownReply = showOnCard(context, item, s, forcedHoldMs) && CardPresenter.current !== item
        if (ownReply || item.cardOnly) {
            if (replaced != null && currentShort == null) restoreNextOrClear(context)
            return
        }
        cancelShortTimers()
        cancelPendingOngoing()
        currentShort = item
        shortShownAt = SystemClock.uptimeMillis()
        val waitMs = if (item.key == TEST_KEY) 0L else burstDelayMs(SystemClock.uptimeMillis(), lastNotifyAt)
        if (waitMs > 0L) {
            // A newer message cancels this task through cancelShortTimers(), so only the latest one is posted.
            val task = Runnable {
                pendingShortRunnable = null
                if (currentShort === item) postShort(context, item, AppSettings.state.value, forcedHoldMs)
            }
            pendingShortRunnable = task
            main.postDelayed(task, waitMs)
        } else {
            postShort(context, item, s, forcedHoldMs)
        }
    }

    /**
     * Puts a notification of a chosen app on the drop card. False = not one for the card, no permission, someone
     * is typing a reply, or the window failed; the capsule then shows it as before.
     */
    private fun showOnCard(context: Context, item: CapsuleItem, s: SettingsData, forcedHoldMs: Long?, fresh: Boolean = true): Boolean {
        val shown = CardPresenter.show(
            context, item, s, isSample = item.key == TEST_KEY, forcedHoldMs = forcedHoldMs, fresh = fresh,
            onOpened = { if (currentShort?.key == item.key) dismissShown(context.applicationContext) },
            onGone = { if (item.kind == CapsulePolicy.Kind.SHORT) lastHash.remove(item.key) },
        )
        if (shown && CardPresenter.current === item && item.key != TEST_KEY) _postedCount.value += 1
        return shown
    }

    private fun postShort(
        context: Context,
        item: CapsuleItem,
        s: SettingsData,
        forcedHoldMs: Long?,
        replay: Boolean = false,
    ) {
        val frames = if (item.style != CapsuleLook.Style.MESSAGE) {
            emptyList()
        } else {
            val all = item.chips.ifEmpty { CapsuleLook.messageFrames(item.title, item.text, person = item.key == TEST_KEY) }
            if (s.capsuleSubtitles) all else all.take(1)
        }
        val animated = frames.size > 1
        val bannerPadMs = if (item.couldPopBanner && forcedHoldMs == null && !replay) BANNER_REFRESH_DELAY_MS else 0L
        val chosenMs = forcedHoldMs ?: (s.capsuleSeconds.coerceIn(3, 60) * 1000L)
        val readMs = if (animated) {
            frames.indices.sumOf { idx -> CapsuleLook.chipFrameMs(frames[idx], idx, frames.size) } + LIVE_FRAME_STEP_MS
        } else {
            0L
        }
        val totalMs = bannerPadMs + maxOf(chosenMs, readMs)
        val endAt = SystemClock.uptimeMillis() + totalMs
        shortShownAt = SystemClock.uptimeMillis()

        val firstLine = frames.firstOrNull()
        if (!notifyCapsule(context, item, s, totalMs, line = firstLine, frameIndex = 0, haloFraction = 1f)) {
            currentShort = null
            restoreNextOrClear(context)
            return
        }
        scheduleShortExpiry(context, item.key, endAt - SystemClock.uptimeMillis())
        when {
            animated -> scheduleFrame(
                context = context,
                item = item,
                frames = frames,
                index = 1,
                endAt = endAt,
                totalMs = totalMs,
                delayMs = CapsuleLook.chipFrameMs(frames[0], 0, frames.size),
            )
            (s.capsuleRich && !isPowerSaving(context)) || bannerPadMs > 0L -> scheduleFrame(
                context = context,
                item = item,
                frames = frames,
                index = 1,
                endAt = endAt,
                totalMs = totalMs,
                delayMs = if (bannerPadMs in 1 until HALO_IDLE_TICK_MS) bannerPadMs else HALO_IDLE_TICK_MS,
            )
        }
    }

    /** Steps through B2 ribbon / A4 waveform frames and updates the A3 countdown halo cleanly. */
    private fun scheduleFrame(
        context: Context,
        item: CapsuleItem,
        frames: List<String>,
        index: Int,
        endAt: Long,
        totalMs: Long,
        delayMs: Long,
    ) {
        val task = Runnable {
            frameRunnable = null
            val leftMs = endAt - SystemClock.uptimeMillis()
            if (currentShort !== item || leftMs < CapsuleLook.RIBBON_FRAME_MS) return@Runnable
            val s = AppSettings.state.value
            val frac = CapsuleLook.haloFraction(leftMs, totalMs)
            if (frames.size <= 1) {
                notifyCapsule(context, item, s, leftMs, countAsNewPost = false, line = frames.firstOrNull(), frameIndex = index, haloFraction = frac)
                if (s.capsuleRich && !isPowerSaving(context) && leftMs >= HALO_IDLE_TICK_MS + CapsuleLook.RIBBON_FRAME_MS) {
                    scheduleFrame(context, item, frames, index + 1, endAt, totalMs, HALO_IDLE_TICK_MS)
                }
                return@Runnable
            }
            val safeIdx = index.coerceIn(0, frames.lastIndex)
            val line = frames[safeIdx]
            notifyCapsule(context, item, s, leftMs, countAsNewPost = false, line = line, frameIndex = safeIdx, haloFraction = frac)
            val stepMs = CapsuleLook.chipFrameMs(line, safeIdx, frames.size)
            when {
                safeIdx + 1 < frames.size ->
                    scheduleFrame(context, item, frames, safeIdx + 1, endAt, totalMs, stepMs)
                // Battery saver: the words run through once and then stand still.
                isPowerSaving(context) -> Unit
                item.stamp == CapsuleLook.Stamp.VOICE && leftMs >= 2 * CapsuleLook.RIBBON_FRAME_MS -> {
                    val waveStart = frames.indexOfFirst { it.startsWith("ılılı ") }.coerceAtLeast(0)
                    scheduleFrame(context, item, frames, waveStart, endAt, totalMs, stepMs)
                }
                leftMs >= 2 * LIVE_FRAME_STEP_MS ->
                    scheduleFrame(context, item, frames, 0, endAt, totalMs, stepMs)
                s.capsuleRich && leftMs >= HALO_IDLE_TICK_MS ->
                    scheduleFrame(context, item, frames.takeLast(1), safeIdx + 1, endAt, totalMs, HALO_IDLE_TICK_MS)
            }
        }
        frameRunnable = task
        main.postDelayed(task, delayMs)
    }

    private fun scheduleShortExpiry(context: Context, key: String, delayMs: Long) {
        shortExpireRunnable?.let { main.removeCallbacks(it) }
        val expireTask = Runnable {
            shortExpireRunnable = null
            if (currentShort?.key == key) {
                lastHash.remove(key)
                currentShort = null
                restoreNextOrClear(context)
            }
        }
        shortExpireRunnable = expireTask
        main.postDelayed(expireTask, delayMs)
    }

    private fun cancelShortTimers() {
        shortExpireRunnable?.let { main.removeCallbacks(it) }
        shortExpireRunnable = null
        frameRunnable?.let { main.removeCallbacks(it) }
        frameRunnable = null
        pendingShortRunnable?.let { main.removeCallbacks(it) }
        pendingShortRunnable = null
    }

    private fun cancelPendingOngoing() {
        pendingOngoingRunnable?.let { main.removeCallbacks(it) }
        pendingOngoingRunnable = null
    }

    /** Calls first, then directions, timers and downloads; the newest wins within one kind. */
    private fun topOngoing(s: SettingsData = AppSettings.state.value): CapsuleItem? =
        if (!s.capsuleOngoingEnabled) {
            null
        } else {
            val now = System.currentTimeMillis()
            ongoingByKey.values.filterNot { it.isOver(now) }.reversed().maxByOrNull {
                when (it.style) {
                    CapsuleLook.Style.CALL -> 4
                    CapsuleLook.Style.NAVIGATION -> 3
                    CapsuleLook.Style.TIMER -> 2
                    else -> if (it.key == AMBIENT_KEY) 0 else 1
                }
            }
        }

    fun isScreenUsable(context: Context): Boolean =
        context.getSystemService(PowerManager::class.java).isInteractive &&
            !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    private fun isPowerSaving(context: Context): Boolean = context.getSystemService(PowerManager::class.java).isPowerSaveMode

    private inline fun skip(why: () -> String) = DebugLog.log("Skip", why)

    private fun restoreNextOrClear(context: Context) {
        cancelPendingOngoing()
        val s = AppSettings.state.value
        val nextOngoing = if (s.capsuleEnabled) topOngoing(s) else null
        if (nextOngoing != null) {
            notifyCapsule(
                context = context,
                item = nextOngoing,
                s = s,
                holdMs = null,
                countAsNewPost = false,
            )
        } else {
            if (displayedKey != null) DebugLog.log("Capsule") { "${Diag.id(displayedKey.orEmpty())} cleared" }
            displayedKey = null
            CapsulePoster.cancel(context)
        }
    }

    private fun notifyCapsule(
        context: Context,
        item: CapsuleItem,
        s: SettingsData,
        holdMs: Long?,
        countAsNewPost: Boolean = true,
        line: String? = null,
        frameIndex: Int = 0,
        haloFraction: Float = 1f,
    ): Boolean {
        if (!PermissionChecker.canPostNotifications(context)) {
            _status.value = stampLine(context.getString(R.string.capsule_diag_no_post))
            return false
        }
        val honor = try {
            CapsulePoster.post(context, item, s, holdMs, line, frameIndex, haloFraction)
        } catch (e: RuntimeException) {
            DebugLog.log("Capsule") { "notify failed: ${e.javaClass.simpleName}" }
            _status.value = stampLine(context.getString(R.string.capsule_diag_notify_failed, e.javaClass.simpleName))
            return false
        }
        displayedKey = item.key
        lastNotifyAt = SystemClock.uptimeMillis()
        if (countAsNewPost && item.key != TEST_KEY) _postedCount.value += 1
        DebugLog.log("Capsule") { "${Diag.id(item.key)} posted kind=${item.kind} style=${item.style} mode=${s.capsuleMode} honor=${CapsulePoster.honorTag(honor)} " +
            "sinceRecv=${System.currentTimeMillis() - item.postedAtMs}ms first=$countAsNewPost subtitle=${line != null} " +
            "hold=$holdMs mayBanner=${item.couldPopBanner} ${Diag.screen(context)}" }
        if (countAsNewPost) {
            main.postDelayed({ _status.value = stampLine(CapsulePoster.describe(context, honor)) }, CHECK_DELAY_MS)
        }
        return true
    }

    private fun stampLine(text: String): String =
        SimpleDateFormat("HH:mm:ss", Locale.US).format(Date()) + "\n" + text

    private inline fun runOnMain(crossinline block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            block()
        } else {
            main.post { block() }
        }
    }

}
