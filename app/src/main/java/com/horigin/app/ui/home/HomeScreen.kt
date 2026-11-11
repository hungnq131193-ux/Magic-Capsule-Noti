package com.horigin.app.ui.home

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.horigin.app.R
import com.horigin.app.core.AppSettings
import com.horigin.app.core.PermissionChecker
import com.horigin.app.core.SettingsData
import com.horigin.app.oem.OemIntents
import com.horigin.app.overlay.OverlayService
import com.horigin.app.ui.common.SectionCard
import com.horigin.app.ui.common.SettingSwitch
import com.horigin.app.ui.common.WarningCard

@Composable
fun HomeScreen(settings: SettingsData, running: Boolean, resumeTick: Int, openPermissions: () -> Unit) {
    val context = LocalContext.current
    val canOverlay = remember(resumeTick) { PermissionChecker.canOverlay(context) }
    val notifAccess = remember(resumeTick) { PermissionChecker.hasNotificationAccess(context) }

    SectionCard {
        Text(stringResource(R.string.home_service), style = MaterialTheme.typography.labelLarge)
        Text(
            stringResource(if (running) R.string.home_running else R.string.home_stopped),
            style = MaterialTheme.typography.headlineSmall,
            color = if (running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        SettingSwitch(
            title = stringResource(R.string.home_master),
            description = stringResource(R.string.home_master_desc),
            checked = settings.masterEnabled && running,
        ) { on ->
            if (on) {
                AppSettings.edit { copy(masterEnabled = true) }
                if (!OverlayService.start(context)) {
                    // The overlay permission is only requested here, when the user turns the island on.
                    OemIntents.startOrDetails(
                        context,
                        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.fromParts("package", context.packageName, null)),
                    )
                }
            } else {
                AppSettings.edit { copy(masterEnabled = false) }
                OverlayService.stop(context)
            }
        }
        Text(
            stringResource(R.string.home_tips),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    if (!canOverlay) {
        WarningCard(stringResource(R.string.home_need_overlay)) {
            TextButton(onClick = openPermissions) { Text(stringResource(R.string.home_open_perms)) }
        }
    }
    if (!notifAccess) {
        WarningCard(stringResource(R.string.home_no_notif_access)) {
            TextButton(onClick = openPermissions) { Text(stringResource(R.string.home_open_perms)) }
        }
    }

    DeviceInfoCards()
}
