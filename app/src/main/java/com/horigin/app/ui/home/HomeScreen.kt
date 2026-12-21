package com.horigin.app.ui.home

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.horigin.app.R
import com.horigin.app.capsule.CapsuleMirror
import com.horigin.app.capsule.MediaCapsuleTracker
import com.horigin.app.core.AppSettings
import com.horigin.app.core.Diag
import com.horigin.app.core.PermissionChecker
import com.horigin.app.core.SettingsData
import com.horigin.app.oem.OemIntents
import com.horigin.app.overlay.GlassIslandService
import com.horigin.app.sources.NotifListener
import com.horigin.app.tiles.MasterTile
import com.horigin.app.ui.common.AppPickerDialog
import com.horigin.app.ui.common.CardTitle
import com.horigin.app.ui.common.SectionCard
import com.horigin.app.ui.common.Segments
import com.horigin.app.ui.common.SettingSwitch
import com.horigin.app.ui.common.WarningCard

@Composable
fun HomeScreen(
    settings: SettingsData,
    listenerConnected: Boolean,
    resumeTick: Int,
    openPermissions: () -> Unit,
) {
    val context = LocalContext.current
    val notifAccess = remember(resumeTick, listenerConnected) { PermissionChecker.hasNotificationAccess(context) }
    val postGranted = remember(resumeTick) { PermissionChecker.canPostNotifications(context) }
    val overlayGranted = remember(resumeTick) { PermissionChecker.canDrawOverlays(context) }

    Warnings(notifAccess, postGranted, overlayGranted, settings.islandGlass, listenerConnected, resumeTick, openPermissions)
    CapsuleDemo(glass = settings.islandGlass)

    SectionCard {
        SettingSwitch(
            title = stringResource(R.string.capsule_enable),
            description = stringResource(
                if (notifAccess) R.string.capsule_enable_desc else R.string.feat_needs_notif_access,
            ),
            checked = settings.capsuleEnabled,
        ) { on ->
            val app = context.applicationContext
            AppSettings.edit(onSaved = { GlassIslandService.sync(app) }) { copy(capsuleEnabled = on) }
            MasterTile.requestUpdate(context)
            if (!on) {
                CapsuleMirror.clearAll(context)
            } else if (!notifAccess || !postGranted) {
                openPermissions()
            } else {
                NotifListener.ensureBound(context)
                NotifListener.reconcileNow()
            }
        }
    }

    SectionCard {
        CardTitle(stringResource(R.string.capsule_events_section))
        KindRow(
            R.drawable.ic_kind_message, Color(0xFF2F80ED), R.string.capsule_short_enable, R.string.capsule_short_desc,
            settings.capsuleShortEnabled,
        ) { on ->
            AppSettings.edit { copy(capsuleShortEnabled = on) }
            if (!on) CapsuleMirror.clearByKind(context, short = true)
        }
        KindRow(
            R.drawable.ic_kind_audio, Color(0xFFFF7A45), R.string.capsule_music_enable, R.string.capsule_music_desc,
            settings.capsuleMusicEnabled,
        ) { on ->
            AppSettings.edit(onSaved = { NotifListener.reconcileNow() }) { copy(capsuleMusicEnabled = on) }
            // The setting is applied a moment later; take the capsule away now.
            if (!on) MediaCapsuleTracker.stopShowing(context)
        }
        KindRow(
            R.drawable.ic_kind_live, Color(0xFF22B573), R.string.capsule_ongoing_enable, R.string.capsule_ongoing_desc,
            settings.capsuleOngoingEnabled,
        ) { on ->
            AppSettings.edit { copy(capsuleOngoingEnabled = on) }
            if (on) NotifListener.reconcileNow() else CapsuleMirror.clearByKind(context, ongoing = true)
        }
    }

    AppsCard(settings)
}

@Composable
private fun Warnings(
    notifAccess: Boolean,
    postGranted: Boolean,
    overlayGranted: Boolean,
    islandGlass: Boolean,
    listenerConnected: Boolean,
    resumeTick: Int,
    openPermissions: () -> Unit,
) {
    val context = LocalContext.current
    if (islandGlass && !overlayGranted) {
        WarningCard(stringResource(R.string.home_no_overlay_glass)) {
            TextButton(onClick = {
                OemIntents.startOrDetails(
                    context,
                    Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.fromParts("package", context.packageName, null)),
                )
            }) { Text(stringResource(R.string.home_grant_overlay)) }
        }
    }
    if (!notifAccess) {
        WarningCard(stringResource(R.string.home_no_notif_access)) {
            TextButton(onClick = openPermissions) { Text(stringResource(R.string.home_open_perms)) }
        }
    } else if (!listenerConnected) {
        WarningCard(stringResource(R.string.home_listener_disconnected)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { NotifListener.ensureBound(context, force = true) }) {
                    Text(stringResource(R.string.home_reconnect))
                }
                TextButton(onClick = {
                    OemIntents.startOrDetails(context, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                }) {
                    Text(stringResource(R.string.home_open_listener_settings))
                }
            }
        }
    }
    if (!postGranted) {
        WarningCard(stringResource(R.string.home_no_post_notif)) {
            TextButton(onClick = openPermissions) { Text(stringResource(R.string.home_open_perms)) }
        }
    }

    // MagicOS freezes the app in the background; frozen, it gets notifications late (0.8.5-log1).
    var freezes by remember(resumeTick) { mutableStateOf(Diag.freezes(context)) }
    if (freezes.first > 0) {
        WarningCard(stringResource(R.string.freeze_warning, freezes.first, (freezes.second + 500) / 1000)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = { OemIntents.openAutoStart(context) }) {
                    Text(stringResource(R.string.freeze_open))
                }
                TextButton(onClick = {
                    Diag.resetFreezes(context)
                    freezes = 0 to 0L
                }) { Text(stringResource(R.string.freeze_done)) }
            }
        }
    }
}

@Composable
private fun KindRow(icon: Int, color: Color, title: Int, description: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(38.dp).background(color, RoundedCornerShape(12.dp)), contentAlignment = Alignment.Center) {
            Icon(painterResource(icon), null, Modifier.size(21.dp), tint = Color.White)
        }
        Spacer(Modifier.width(12.dp))
        SettingSwitch(stringResource(title), stringResource(description), checked, onChange = onChange)
    }
}

@Composable
private fun AppsCard(settings: SettingsData) {
    val context = LocalContext.current
    var showPicker by remember { mutableStateOf(false) }

    fun update(all: Boolean, chosen: Set<String>, blocked: Set<String>) {
        AppSettings.edit(onSaved = { NotifListener.reconcileNow() }) {
            copy(capsuleAllApps = all, capsuleApps = chosen, capsuleBlockedApps = blocked)
        }
        CapsuleMirror.pruneApps(context, all, chosen, blocked)
    }

    SectionCard {
        CardTitle(stringResource(R.string.capsule_app_scope_title))
        Segments(
            listOf(stringResource(R.string.capsule_all_apps), stringResource(R.string.capsule_per_app_mode)),
            if (settings.capsuleAllApps) 0 else 1,
            Modifier.padding(vertical = 10.dp),
        ) {
            update(it == 0, settings.capsuleApps, settings.capsuleBlockedApps)
            if (it == 1 && settings.capsuleApps.isEmpty()) showPicker = true
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val none = !settings.capsuleAllApps && settings.capsuleApps.isEmpty()
            Column(Modifier.weight(1f)) {
                Text(
                    when {
                        none -> stringResource(R.string.capsule_no_apps_warn)
                        !settings.capsuleAllApps -> stringResource(R.string.capsule_apps, settings.capsuleApps.size)
                        settings.capsuleBlockedApps.isEmpty() -> stringResource(R.string.capsule_apps_all_active)
                        else -> stringResource(R.string.capsule_apps_all_except, settings.capsuleBlockedApps.size)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (none) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface,
                )
            }
            Spacer(Modifier.width(10.dp))
            FilledTonalButton(onClick = { showPicker = true }) { Text(stringResource(R.string.feat_choose)) }
        }
    }

    if (showPicker) {
        AppPickerDialog(
            title = stringResource(R.string.capsule_apps_title),
            allApps = settings.capsuleAllApps,
            selected = settings.capsuleApps,
            blocked = settings.capsuleBlockedApps,
            onUpdate = ::update,
            onClose = { showPicker = false },
        )
    }
}
