package com.horigin.app.oem

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import com.horigin.app.core.DebugLog

/**
 * Best-effort shortcuts into vendor "auto-start / background" and notification settings pages.
 * Every attempt is guarded and falls back to the standard app-details or Settings page.
 */
object OemIntents {
    private val honor = listOf(
        "com.hihonor.systemmanager" to "com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
        "com.hihonor.systemmanager" to "com.hihonor.systemmanager.appcontrol.activity.StartupAppControlActivity",
        "com.huawei.systemmanager" to "com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
    )
    private val vivo = listOf(
        "com.vivo.permissionmanager" to "com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
        "com.iqoo.secure" to "com.iqoo.secure.ui.phoneoptimize.BgStartUpManager",
        "com.iqoo.secure" to "com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity",
        "com.vivo.abe" to "com.vivo.applicationbehaviorengine.ui.ExcessivePowerManagerActivity",
    )
    private val xiaomi = listOf(
        "com.miui.securitycenter" to "com.miui.permcenter.autostart.AutoStartManagementActivity",
    )
    private val oppo = listOf(
        "com.coloros.safecenter" to "com.coloros.safecenter.startupapp.StartupAppListActivity",
        "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
        "com.oppo.safe" to "com.oppo.safe.permission.startup.StartupAppListActivity",
        "com.oplus.battery" to "com.oplus.startupapp.view.StartupAppListActivity",
    )

    private fun candidates(): List<Pair<String, String>> {
        val maker = (Build.MANUFACTURER + " " + Build.BRAND).lowercase()
        return when {
            maker.contains("honor") || maker.contains("huawei") -> honor
            maker.contains("vivo") || maker.contains("iqoo") -> vivo
            maker.contains("xiaomi") || maker.contains("redmi") || maker.contains("poco") -> xiaomi
            maker.contains("oppo") || maker.contains("realme") || maker.contains("oneplus") -> oppo
            else -> emptyList()
        }
    }

    /** Opens the vendor auto-start / app-launch page if one responds, otherwise app details. */
    fun openAutoStart(context: Context) {
        for ((pkg, cls) in candidates()) {
            val intent = Intent().setComponent(ComponentName(pkg, cls)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (tryStart(context, intent)) {
                DebugLog.log("Oem", "opened $cls")
                return
            }
        }
        openAppDetails(context)
    }

    /** Opens the system Notification & Status Bar settings (where Magic Capsule lives on MagicOS). */
    fun openSystemNotificationSettings(context: Context) {
        val list = listOf(
            Intent("android.settings.NOTIFICATION_SETTINGS").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        for (intent in list) {
            if (tryStart(context, intent)) return
        }
    }

    /** Opens one notification channel of another app, or that app's notification page. */
    fun openChannelSettings(context: Context, pkg: String, channelId: String) {
        val channel = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
            .putExtra(Settings.EXTRA_CHANNEL_ID, channelId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val app = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!tryStart(context, channel) && !tryStart(context, app)) openSystemNotificationSettings(context)
    }

    fun openAppDetails(context: Context) {
        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (!tryStart(context, intent)) {
            tryStart(context, Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    /** Starts [intent]; when it fails, falls back to the app-details page. */
    fun startOrDetails(context: Context, intent: Intent) {
        if (!tryStart(context, intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))) openAppDetails(context)
    }

    private fun tryStart(context: Context, intent: Intent): Boolean = try {
        context.startActivity(intent)
        true
    } catch (e: Exception) {
        false
    }
}
