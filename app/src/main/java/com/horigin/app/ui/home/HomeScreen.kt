package com.horigin.app.ui.home

import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.horigin.app.R
import com.horigin.app.capsule.CapsuleLook
import com.horigin.app.capsule.CapsuleMirror
import com.horigin.app.capsule.HonorCapsule
import com.horigin.app.capsule.LiveUpdate
import com.horigin.app.core.AppSettings
import com.horigin.app.core.Diag
import com.horigin.app.core.PermissionChecker
import com.horigin.app.core.SettingsData
import com.horigin.app.oem.OemIntents
import com.horigin.app.sources.NotifListener
import com.horigin.app.tiles.MasterTile
import com.horigin.app.ui.common.AppPickerDialog
import com.horigin.app.ui.common.SectionCard
import com.horigin.app.ui.common.SettingSlider
import com.horigin.app.ui.common.SettingSwitch
import com.horigin.app.ui.common.WarningCard

private const val TEST_DELAY_MS = 3_000L

private val testStyles = listOf(
    R.string.look_try_message to CapsuleLook.Style.MESSAGE,
    R.string.look_try_call to CapsuleLook.Style.CALL,
    R.string.look_try_progress to CapsuleLook.Style.PROGRESS,
)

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
    val capsuleStatus by CapsuleMirror.status.collectAsState()
    val postedCount by CapsuleMirror.postedCount.collectAsState()
    val honorApi = remember { HonorCapsule.available() }
    val liveAllowed = remember(resumeTick) { LiveUpdate.canPost(context) }
    var showAppPicker by remember { mutableStateOf(false) }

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

    TestLogCard()

    SectionCard {
        Text(stringResource(R.string.capsule_section), style = MaterialTheme.typography.labelLarge)
        SettingSwitch(
            title = stringResource(R.string.capsule_enable),
            description = stringResource(
                if (notifAccess) R.string.capsule_enable_desc else R.string.feat_needs_notif_access,
            ),
            checked = settings.capsuleEnabled,
        ) { on ->
            AppSettings.edit { copy(capsuleEnabled = on) }
            MasterTile.requestUpdate(context)
            if (on) {
                if (!notifAccess || !postGranted) {
                    openPermissions()
                } else {
                    NotifListener.ensureBound(context)
                    NotifListener.reconcileNow()
                }
            } else {
                CapsuleMirror.clearAll(context)
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 6.dp))
        Text(
            stringResource(R.string.capsule_app_scope_title),
            style = MaterialTheme.typography.labelLarge,
        )
        Spacer(Modifier.height(2.dp))
        OptionRadioRow(
            title = stringResource(R.string.capsule_all_apps),
            subtitle = stringResource(R.string.capsule_all_apps_desc),
            selected = settings.capsuleAllApps,
        ) {
            AppSettings.edit { copy(capsuleAllApps = true, capsuleEnabled = true) }
            CapsuleMirror.pruneApps(context, true, settings.capsuleApps, settings.capsuleBlockedApps)
            NotifListener.reconcileNow()
        }
        OptionRadioRow(
            title = stringResource(R.string.capsule_per_app_mode),
            subtitle = stringResource(R.string.capsule_per_app_mode_desc),
            selected = !settings.capsuleAllApps,
        ) {
            AppSettings.edit { copy(capsuleAllApps = false) }
            CapsuleMirror.pruneApps(context, false, settings.capsuleApps, settings.capsuleBlockedApps)
            NotifListener.reconcileNow()
            if (settings.capsuleApps.isEmpty()) showAppPicker = true
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                val summary = if (settings.capsuleAllApps) {
                    if (settings.capsuleBlockedApps.isEmpty()) {
                        stringResource(R.string.capsule_apps_all_active)
                    } else {
                        stringResource(R.string.capsule_apps_all_except, settings.capsuleBlockedApps.size)
                    }
                } else {
                    stringResource(R.string.capsule_apps, settings.capsuleApps.size)
                }
                Text(summary, style = MaterialTheme.typography.bodyMedium)
                Text(
                    stringResource(
                        if (settings.capsuleAllApps) R.string.capsule_apps_exclude_desc else R.string.capsule_apps_desc,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            OutlinedButton(onClick = { showAppPicker = true }) {
                Text(stringResource(R.string.feat_choose))
            }
        }
        if (settings.capsuleEnabled && !settings.capsuleAllApps && settings.capsuleApps.isEmpty()) {
            Spacer(Modifier.height(4.dp))
            Text(
                stringResource(R.string.capsule_no_apps_warn),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }

    SectionCard {
        Text(stringResource(R.string.capsule_events_section), style = MaterialTheme.typography.labelLarge)
        SettingSwitch(
            title = stringResource(R.string.capsule_short_enable),
            description = stringResource(R.string.capsule_short_desc),
            checked = settings.capsuleShortEnabled,
        ) { on ->
            AppSettings.edit { copy(capsuleShortEnabled = on) }
            if (!on) CapsuleMirror.clearByKind(context, short = true)
        }
        if (settings.capsuleShortEnabled) {
            SettingSlider(
                stringResource(R.string.capsule_seconds, settings.capsuleSeconds),
                settings.capsuleSeconds,
                3..30,
            ) { AppSettings.edit { copy(capsuleSeconds = it) } }
        }
        HorizontalDivider()
        SettingSwitch(
            title = stringResource(R.string.capsule_music_enable),
            description = stringResource(R.string.capsule_music_desc),
            checked = settings.capsuleMusicEnabled,
        ) { on ->
            AppSettings.edit { copy(capsuleMusicEnabled = on) }
            if (on) {
                NotifListener.reconcileNow()
            } else {
                CapsuleMirror.clearByKind(context, media = true)
            }
        }
        if (settings.capsuleMusicEnabled) {
            TextButton(onClick = { OemIntents.openSystemNotificationSettings(context) }) {
                Text(stringResource(R.string.capsule_open_system_capsule))
            }
        }
        HorizontalDivider()
        SettingSwitch(
            title = stringResource(R.string.capsule_ongoing_enable),
            description = stringResource(R.string.capsule_ongoing_desc),
            checked = settings.capsuleOngoingEnabled,
        ) { on ->
            AppSettings.edit { copy(capsuleOngoingEnabled = on) }
            if (on) {
                NotifListener.reconcileNow()
            } else {
                CapsuleMirror.clearByKind(context, ongoing = true)
            }
        }
        HorizontalDivider()
        SettingSwitch(
            title = stringResource(R.string.capsule_hide_text),
            description = stringResource(R.string.capsule_hide_text_desc),
            checked = settings.capsuleHideText,
        ) { AppSettings.edit { copy(capsuleHideText = it) } }
    }

    SectionCard {
        Text(stringResource(R.string.look_section), style = MaterialTheme.typography.labelLarge)
        SettingSwitch(
            title = stringResource(R.string.look_rich),
            description = stringResource(R.string.look_rich_desc),
            checked = settings.capsuleRich,
        ) { AppSettings.edit { copy(capsuleRich = it) } }
        if (settings.capsuleRich) {
            SettingSwitch(
                title = stringResource(R.string.look_subtitles),
                description = stringResource(R.string.look_subtitles_desc),
                checked = settings.capsuleSubtitles,
            ) { AppSettings.edit { copy(capsuleSubtitles = it) } }
            SettingSwitch(
                title = stringResource(R.string.look_experimental),
                description = stringResource(R.string.look_experimental_desc),
                checked = settings.capsuleExperimental,
            ) { AppSettings.edit { copy(capsuleExperimental = it) } }
        }
        Text(
            stringResource(R.string.look_try),
            Modifier.padding(top = 4.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for ((label, style) in testStyles) {
                TextButton(onClick = {
                    CapsuleMirror.sendTest(context, style, TEST_DELAY_MS)
                    Toast.makeText(context, R.string.look_try_hint, Toast.LENGTH_SHORT).show()
                }) { Text(stringResource(label)) }
            }
        }
        if (capsuleStatus.isNotEmpty()) Text(capsuleStatus, style = MaterialTheme.typography.bodySmall)
    }

    BannerCard(settings, resumeTick)

    SectionCard {
        Text(stringResource(R.string.capsule_mode), style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(4.dp))
        CapsuleModeRow(R.string.capsule_mode_auto, settings.capsuleMode == CapsuleMirror.MODE_AUTO) {
            AppSettings.edit { copy(capsuleMode = CapsuleMirror.MODE_AUTO) }
        }
        CapsuleModeRow(R.string.capsule_mode_honor, settings.capsuleMode == CapsuleMirror.MODE_HONOR) {
            AppSettings.edit { copy(capsuleMode = CapsuleMirror.MODE_HONOR) }
        }
        CapsuleModeRow(R.string.capsule_mode_live, settings.capsuleMode == CapsuleMirror.MODE_LIVE) {
            AppSettings.edit { copy(capsuleMode = CapsuleMirror.MODE_LIVE) }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Text(
            stringResource(
                R.string.capsule_device,
                stringResource(if (honorApi) R.string.capsule_yes else R.string.capsule_no),
                stringResource(
                    when (liveAllowed) {
                        true -> R.string.capsule_live_allowed
                        false -> R.string.capsule_live_blocked
                        null -> R.string.capsule_live_unsupported
                    },
                ),
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            stringResource(
                R.string.capsule_listener_status,
                stringResource(
                    if (listenerConnected) R.string.capsule_listener_ok else R.string.capsule_listener_off,
                ),
                postedCount,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        if (LiveUpdate.supported()) {
            OutlinedButton(onClick = { LiveUpdate.openSettings(context) }) {
                Text(stringResource(R.string.capsule_live_settings))
            }
        }
    }

    if (showAppPicker) {
        AppPickerDialog(
            title = stringResource(R.string.capsule_apps_title),
            allApps = settings.capsuleAllApps,
            selected = settings.capsuleApps,
            blocked = settings.capsuleBlockedApps,
            onUpdate = { nextAll, nextSelected, nextBlocked ->
                AppSettings.edit {
                    copy(
                        capsuleAllApps = nextAll,
                        capsuleApps = nextSelected,
                        capsuleBlockedApps = nextBlocked,
                        capsuleEnabled = if (nextAll || nextSelected.isNotEmpty()) true else capsuleEnabled,
                    )
                }
                CapsuleMirror.pruneApps(context, nextAll, nextSelected, nextBlocked)
                NotifListener.reconcileNow()
            },
            onClose = { showAppPicker = false },
        )
    }
}

@Composable
private fun OptionRadioRow(
    title: String,
    subtitle: String,
    selected: Boolean,
    onSelect: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onSelect).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onSelect)
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CapsuleModeRow(title: Int, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = onSelect)
        Text(stringResource(title), style = MaterialTheme.typography.bodyMedium)
    }
}
