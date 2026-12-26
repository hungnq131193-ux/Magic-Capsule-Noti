package com.horigin.app.sources

import android.app.KeyguardManager
import android.app.Notification
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.content.ContextCompat
import androidx.core.os.BundleCompat
import com.horigin.app.R
import com.horigin.app.capsule.CapsuleMirror
import com.horigin.app.capsule.CapsulePolicy
import com.horigin.app.capsule.IslandExtras
import com.horigin.app.core.AppSettings
import com.horigin.app.core.DebugLog
import com.horigin.app.core.Diag
import com.horigin.app.core.PermissionChecker
import com.horigin.app.grip.CallWatch
import com.horigin.app.overlay.CameraWatch
import com.horigin.app.overlay.DropCard
import com.horigin.app.tiles.MasterTile
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Forwards notifications and active media playback from allowed apps to [CapsuleMirror].
 * Content is never stored on disk or written to logs.
 */
class NotifListener : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    /** 0 while the screen is off; goes up each time it lights or is unlocked. */
    private val awake = MutableStateFlow(1)
    private val live by lazy { LiveInfo(applicationContext, scope, awake) }
    private val calls by lazy { CallWatch(this, scope, awake) }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            DebugLog.log("Screen") { "${intent.action?.substringAfterLast('.')} ${Diag.screen(context)}" }
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> CapsuleMirror.onScreenOff(context)
                Intent.ACTION_USER_PRESENT -> onUsable(context)
                Intent.ACTION_SCREEN_ON ->
                    if (!context.getSystemService(KeyguardManager::class.java).isKeyguardLocked) onUsable(context)
            }
            awake.value = if (intent.action == Intent.ACTION_SCREEN_OFF) 0 else awake.value + 1
        }

        private fun onUsable(context: Context) {
            CapsuleMirror.onScreenUsable(context)
            live.onUsable()
        }
    }

    override fun onCreate() {
        super.onCreate()
        awake.value = if (getSystemService(PowerManager::class.java).isInteractive) 1 else 0
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        ContextCompat.registerReceiver(this, screenReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onDestroy() {
        unregisterReceiver(screenReceiver)
        if (instance === this) instance = null
        _connected.value = false
        calls.stop()
        scope.cancel()
        DropCard.standBy(this, false)
        CameraWatch.watch(this, false)
        // Access was taken away, not just a rebind: nothing would ever update or remove what is on the capsule now.
        if (!PermissionChecker.hasNotificationAccess(this)) CapsuleMirror.clearAll(applicationContext)
        super.onDestroy()
    }

    override fun onListenerConnected() {
        instance = this
        _connected.value = true
        DebugLog.log("Notif") { "listener connected" }
        MasterTile.requestUpdate(applicationContext)
        scope.launch {
            AppSettings.awaitLoaded()
            reconcileActive(missedSinceMs = lastConnectedMs)
        }
        live.start()
        calls.start()
        standByJob?.cancel()
        standByJob = scope.launch {
            AppSettings.awaitLoaded()
            AppSettings.state.map { it.needsStandBy }.distinctUntilChanged()
                .collect { DropCard.standBy(this@NotifListener, it) }
        }
        scope.launch {
            AppSettings.awaitLoaded()
            IslandExtras.restore(this@NotifListener)
        }
    }

    override fun onInterruptionFilterChanged(interruptionFilter: Int) {
        val on = interruptionFilter != INTERRUPTION_FILTER_ALL && interruptionFilter != INTERRUPTION_FILTER_UNKNOWN
        CapsuleMirror.showBrief(this, if (on) "🌙" else "🔔", getString(if (on) R.string.dnd_on else R.string.dnd_off))
    }

    private var standByJob: Job? = null

    override fun onListenerDisconnected() {
        lastConnectedMs = System.currentTimeMillis()
        if (instance === this) instance = null
        _connected.value = false
        calls.stop()
        DebugLog.log("Notif") { "listener disconnected" }
        MasterTile.requestUpdate(applicationContext)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification, rankingMap: RankingMap?) {
        Diag.posted(this, sbn)
        if (sbn.packageName == packageName) return
        calls.posted(sbn)
        rememberSeenApp(sbn)
        if (AppSettings.isLoaded) {
            CapsuleMirror.onPosted(this, sbn, rankingMap)
        } else {
            scope.launch {
                AppSettings.awaitLoaded()
                CapsuleMirror.onPosted(this@NotifListener, sbn, currentRankingSafe())
            }
        }
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification, rankingMap: RankingMap?, reason: Int) {
        calls.removed(sbn)
        CapsuleMirror.onRemoved(this, sbn, reason)
    }

    private fun reconcileActive(missedSinceMs: Long? = null) {
        val list = try {
            activeNotifications
        } catch (_: RuntimeException) {
            null
        }
        if (list != null) {
            for (sbn in list) {
                if (sbn.packageName != packageName) rememberSeenApp(sbn)
            }
            CapsuleMirror.reconcileOngoing(this, list, currentRankingSafe(), missedSinceMs)
        }
    }

    private fun rememberSeenApp(sbn: StatusBarNotification) {
        val pkg = sbn.packageName
        if (!CapsulePolicy.isCandidatePackage(pkg, packageName)) return
        val info = extractAppInfo(sbn.notification, pkg)
        if (info != null) {
            seenAppInfos[pkg] = info
        } else {
            seenPackagesSet.add(pkg)
        }
    }

    private fun currentRankingSafe(): RankingMap? = try {
        currentRanking
    } catch (_: RuntimeException) {
        null
    }

    companion object {
        private const val REBIND_COOLDOWN_MS = 4_000L
        private const val UNBIND_SETTLE_MS = 500L
        private const val EXTRA_BUILDER_APP_INFO = "android.appInfo"

        @Volatile
        private var instance: NotifListener? = null

        @Volatile
        private var lastRebindElapsedMs: Long = 0L

        /** Wall-clock time the listener was last connected; 0 after a process start. */
        @Volatile
        private var lastConnectedMs: Long = 0L

        private val seenAppInfos = ConcurrentHashMap<String, ApplicationInfo>()
        private val seenPackagesSet = ConcurrentHashMap.newKeySet<String>()

        private val _connected = MutableStateFlow(false)
        val connected: StateFlow<Boolean> = _connected

        fun extractAppInfo(n: Notification?, expectedPkg: String? = null): ApplicationInfo? {
            val extras = n?.extras ?: return null
            val info = try {
                BundleCompat.getParcelable(extras, EXTRA_BUILDER_APP_INFO, ApplicationInfo::class.java)
            } catch (_: RuntimeException) {
                null
            } ?: return null
            if (expectedPkg != null && !CapsulePolicy.isMatchingAppInfo(expectedPkg, info.packageName)) {
                return null
            }
            return info
        }

        fun cachedAppInfo(pkg: String): ApplicationInfo? = seenAppInfos[pkg]

        fun seenPackages(): Set<String> = HashSet<String>().apply {
            addAll(seenAppInfos.keys)
            addAll(seenPackagesSet)
        }

        fun activeNotificationsSnapshot(): Array<StatusBarNotification>? = try {
            instance?.activeNotifications
        } catch (_: RuntimeException) {
            null
        }

        /** Replays active ongoing notifications and playing media sessions if bound. */
        fun reconcileNow() {
            instance?.let { listener ->
                listener.scope.launch {
                    AppSettings.awaitLoaded()
                    listener.reconcileActive()
                    // Switching off cleared the pin and the timer too.
                    IslandExtras.restore(listener)
                }
            }
        }

        /**
         * Binds a listener that is already connected anew; [requestRebind] alone does nothing then. Only at binding does
         * Android decide whether this app may see hidden texts. Call it with the app open: until the second step the
         * listener is off, and opening the app ([ensureBound]) would put it back.
         */
        fun bindAnew(context: Context) {
            val now = instance ?: return ensureBound(context, force = true)
            try {
                now.requestUnbind()
            } catch (e: RuntimeException) {
                DebugLog.log("Notif") { "requestUnbind failed: ${e.javaClass.simpleName}" }
            }
            val cn = ComponentName(context.applicationContext, NotifListener::class.java)
            Handler(Looper.getMainLooper()).postDelayed({
                try {
                    requestRebind(cn)
                } catch (e: RuntimeException) {
                    DebugLog.log("Notif") { "requestRebind failed: ${e.javaClass.simpleName}" }
                }
            }, UNBIND_SETTLE_MS)
        }

        /**
         * Forces Android / MagicOS NotificationManagerService to rebind this listener when
         * Notification Access is granted in Settings but the service is not currently connected
         * (common after an in-place APK update or aggressive OEM background cleanup).
         */
        fun ensureBound(context: Context, force: Boolean = false) {
            if (!PermissionChecker.hasNotificationAccess(context)) return
            if (_connected.value && !force) return
            val now = SystemClock.elapsedRealtime()
            if (!force && lastRebindElapsedMs != 0L && (now - lastRebindElapsedMs) < REBIND_COOLDOWN_MS) {
                return
            }
            lastRebindElapsedMs = now
            val app = context.applicationContext
            val cn = ComponentName(app, NotifListener::class.java)
            try {
                val pm = app.packageManager
                pm.setComponentEnabledSetting(
                    cn,
                    PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    PackageManager.DONT_KILL_APP,
                )
                pm.setComponentEnabledSetting(
                    cn,
                    PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
                    PackageManager.DONT_KILL_APP,
                )
            } catch (e: RuntimeException) {
                DebugLog.log("Notif") { "component toggle failed: ${e.javaClass.simpleName}" }
            }
            try {
                requestRebind(cn)
                DebugLog.log("Notif") { "rebind requested (force=$force)" }
            } catch (e: RuntimeException) {
                DebugLog.log("Notif") { "requestRebind failed: ${e.javaClass.simpleName}" }
            }
        }
    }
}
