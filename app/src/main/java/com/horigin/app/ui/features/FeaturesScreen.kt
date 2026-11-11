package com.horigin.app.ui.features

import androidx.compose.material3.HorizontalDivider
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
import com.horigin.app.ui.common.SectionCard
import com.horigin.app.ui.common.SettingSlider
import com.horigin.app.ui.common.SettingSwitch
import com.horigin.app.ui.common.WarningCard

@Composable
fun FeaturesScreen(settings: SettingsData, resumeTick: Int, openPermissions: () -> Unit) {
    val context = LocalContext.current
    val notifAccess = remember(resumeTick) { PermissionChecker.hasNotificationAccess(context) }

    if (!notifAccess) {
        WarningCard(stringResource(R.string.home_no_notif_access)) {
            TextButton(onClick = openPermissions) { Text(stringResource(R.string.home_open_perms)) }
        }
    }

    SectionCard {
        // Turning on a feature that needs notification access sends the user to the permission page.
        fun needsAccess(on: Boolean) {
            if (on && !notifAccess) openPermissions()
        }
        SettingSwitch(
            stringResource(R.string.feat_music),
            stringResource(if (notifAccess) R.string.feat_music_desc else R.string.feat_needs_notif_access),
            settings.musicEnabled,
        ) {
            AppSettings.edit { copy(musicEnabled = it) }
            needsAccess(it)
        }
        HorizontalDivider()
        SettingSwitch(
            stringResource(R.string.feat_notif),
            stringResource(if (notifAccess) R.string.feat_notif_desc else R.string.feat_needs_notif_access),
            settings.notifEnabled,
        ) {
            AppSettings.edit { copy(notifEnabled = it) }
            needsAccess(it)
        }
        SettingSlider(
            stringResource(R.string.feat_notif_seconds, settings.notifSeconds),
            settings.notifSeconds,
            2..10,
        ) { AppSettings.edit { copy(notifSeconds = it) } }
        HorizontalDivider()
        SettingSwitch(
            stringResource(R.string.feat_charge),
            stringResource(R.string.feat_charge_desc),
            settings.chargeEnabled,
        ) { AppSettings.edit { copy(chargeEnabled = it) } }
        HorizontalDivider()
        SettingSwitch(
            stringResource(R.string.feat_dual),
            stringResource(R.string.feat_dual_desc),
            settings.dualIsland,
        ) { AppSettings.edit { copy(dualIsland = it) } }
    }

    SectionCard {
        SettingSwitch(
            stringResource(R.string.feat_fullscreen),
            stringResource(R.string.feat_fullscreen_desc),
            settings.hideInFullscreen,
        ) { AppSettings.edit { copy(hideInFullscreen = it) } }
        HorizontalDivider()
        SettingSwitch(
            stringResource(R.string.feat_landscape),
            stringResource(R.string.feat_landscape_desc),
            settings.hideInLandscape,
        ) { AppSettings.edit { copy(hideInLandscape = it) } }
        HorizontalDivider()
        SettingSwitch(
            stringResource(R.string.feat_autostart),
            stringResource(R.string.feat_autostart_desc),
            settings.autoStart,
        ) { AppSettings.edit { copy(autoStart = it) } }
    }
}
