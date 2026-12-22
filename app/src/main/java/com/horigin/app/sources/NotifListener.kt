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
import android.os.PowerManager
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import androidx.core.content.ContextCompat
import androidx.core.os.BundleCompat
import com.horigin.app.capsule.CapsuleMirror
import com.horigin.app.capsule.CapsulePolicy
import com.horigin.app.capsule.HonorCapsule
import com.horigin.app.capsule.IslandExtras
import com.horigin.app.core.AppSettings
import com.horigin.app.core.DebugLog
import com.horigin.app.core.Diag
import com.horigin.app.core.PermissionChecker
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Forwards notifications and active media playback from allowed apps to [CapsuleMirror].
 * Content is never stored on disk or written to logs.
 */
class NotifListener : NotificationListenerService() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val screenOn = MutableStateFlow(true)

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            DebugLog.log("Screen", "${intent.action?.substringAfterLast('.')} ${Diag.screen(context)}")
            if (intent.action != Intent.ACTION_USER_PRESENT) screenOn.value = intent.action == Intent.ACTION_SCREEN_ON
            when (intent.action) {
                Intent.ACTION_SCREEN_OFF -> CapsuleMirror.onScreenOff(context)
                Intent.ACTION_USER_PRESENT -> CapsuleMirror.onScreenUsable(context)
                Intent.ACTION_SCREEN_ON ->
                    if (!context.getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
                        CapsuleMirror.onScreenUsable(context)
                    }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        AppSettings.init(applicationContext)
        screenOn.value = getSystemService(PowerManager::class.java).isInteractive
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
        scope.cancel()
        DropCard.standBy(this, false)
        super.onDestroy()
    }

    override fun onListenerConnected() {
        instance = this
        _connected.value = true
        DebugLog.log("Notif", "listener connected")
        MasterTile.requestUpdate(applicationContext)
        scope.launch {
            AppSettings.awaitLoaded()
            HonorCapsule.capabilities().forEach { DebugLog.log("Honor", it) }
            reconcileActive(missedSinceMs = lastConnectedMs)
        }
        startWeather()
        standByJob?.cancel()
        standByJob = scope.launch {
            AppSettings.awaitLoaded()
            AppSettings.state.map { it.capsuleEnabled && it.dropEnabled }.distinctUntilChanged()
                .collect { DropCard.standBy(this@NotifListener, it) }
        }
        scope.launch {
            AppSettings.awaitLoaded()
            IslandExtras.restore(this@NotifListener)
        }
    }

    override fun onInterruptionFilterChanged(interruptionFilter: Int) {
        val on = interruptionFilter != INTERRUPTION_FILTER_ALL && interruptionFilter != INTERRUPTION_FILTER_UNKNOWN
        CapsuleMirror.showBrief(this, if (on) "🌙" else "🔔", getString(if (on) com.horigin.app.R.string.dnd_on else com.horigin.app.R.string.dnd_off))
    }

    private var weatherJob: Job? = null
    private var standByJob: Job? = null

    /**
     * Weather capsule: looks every 30 s while the switch is on and the screen is lit, downloads less often
     * (see [WeatherSource]). Nothing at all runs while the screen is off.
     * ponytail: runs only while MagicOS keeps this process unfrozen; no foreground service by design.
     */
    private fun startWeather() {
        weatherJob?.cancel()
        weatherJob = scope.launch {
            AppSettings.awaitLoaded()
            AppSettings.state
                .map { s ->
                    listOf(
                        s.capsuleEnabled && s.capsuleOngoingEnabled && s.weatherEnabled && s.weatherLat.isNotEmpty(),
                        s.weatherPlace,
                        s.weatherLat,
                        s.weatherLon,
                    )
                }
                .distinctUntilChanged()
                .collectLatest { (on, place, lat, lon) ->
                    if (on != true) {
                        WeatherSource.clear()
                        CapsuleMirror.showWeather(this@NotifListener, null)
                        return@collectLatest
                    }
                    screenOn.collectLatest { lit ->
                        while (lit) {
                            WeatherSource.refresh(place as String, lat as String, lon as String)
                            CapsuleMirror.showWeather(this@NotifListener, WeatherSource.current.value)
                            delay(WeatherSource.REFRESH_MS)
                        }
                    }
                }
        }
    }

    override fun onListenerDisconnected() {
        lastConnectedMs = System.currentTimeMillis()
        if (instance === this) instance = null
        _connected.value = false
        DebugLog.log("Notif", "listener disconnected")
        MasterTile.requestUpdate(applicationContext)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification, rankingMap: RankingMap?) {
        Diag.posted(this, sbn, rankingMap)
        if (sbn.packageName == packageName) return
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
                DebugLog.log("Notif", "component toggle failed: ${e.javaClass.simpleName}")
            }
            try {
                requestRebind(cn)
                DebugLog.log("Notif", "rebind requested (force=$force)")
            } catch (e: RuntimeException) {
                DebugLog.log("Notif", "requestRebind failed: ${e.javaClass.simpleName}")
            }
        }
    }
}
