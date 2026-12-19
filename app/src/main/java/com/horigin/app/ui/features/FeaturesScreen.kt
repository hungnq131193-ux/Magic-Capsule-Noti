package com.horigin.app.ui.features

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import com.horigin.app.sources.WeatherSource
import kotlinx.coroutines.launch
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.horigin.app.R
import com.horigin.app.capsule.CapsuleMirror
import com.horigin.app.capsule.HonorCapsule
import com.horigin.app.capsule.LiveUpdate
import com.horigin.app.core.AppSettings
import com.horigin.app.core.PermissionChecker
import com.horigin.app.core.SettingsData
import com.horigin.app.overlay.OverlayService
import com.horigin.app.sources.NoiseSource
import com.horigin.app.ui.common.AppPickerDialog
import com.horigin.app.ui.common.SectionCard
import com.horigin.app.ui.common.SettingSlider
import com.horigin.app.ui.common.SettingSwitch
import com.horigin.app.ui.common.WarningCard

private const val DIALOG_NONE = 0
private const val DIALOG_POPUP_WARNING = 1
private const val DIALOG_POPUP_APPS = 2
private const val DIALOG_BLOCKED_APPS = 3
private const val DIALOG_WEATHER_PLACE = 4
private const val DIALOG_CAPSULE_APPS = 5

@Composable
fun FeaturesScreen(settings: SettingsData, resumeTick: Int, openPermissions: () -> Unit) {
    val context = LocalContext.current
    val notifAccess = remember(resumeTick) { PermissionChecker.hasNotificationAccess(context) }
    val running by OverlayService.running.collectAsState()
    val micActive by OverlayService.micActive.collectAsState()
    val capsuleStatus by CapsuleMirror.status.collectAsState()
    val honorApi = remember { HonorCapsule.available() }
    val liveAllowed = remember(resumeTick) { LiveUpdate.canPost(context) }
    var dialog by remember { mutableIntStateOf(DIALOG_NONE) }

    // The microphone permission is requested only at the moment the noise meter is switched on.
    val micLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            AppSettings.edit { copy(dbEnabled = true) }
            OverlayService.refresh(context)
        }
    }

    fun needsAccess(on: Boolean) {
        if (on && !notifAccess) openPermissions()
    }
    val accessDesc: @Composable (Int) -> String = { normal ->
        stringResource(if (notifAccess) normal else R.string.feat_needs_notif_access)
    }

    if (!notifAccess) {
        WarningCard(stringResource(R.string.home_no_notif_access)) {
            TextButton(onClick = openPermissions) { Text(stringResource(R.string.home_open_perms)) }
        }
    }

    SectionCard {
        Text(stringResource(R.string.feat_section_islands), style = MaterialTheme.typography.labelLarge)
        SettingSwitch(stringResource(R.string.feat_call), accessDesc(R.string.feat_call_desc), settings.callEnabled) {
            AppSettings.edit { copy(callEnabled = it) }
            needsAccess(it)
        }
        HorizontalDivider()
        SettingSwitch(
            stringResource(R.string.feat_progress),
            accessDesc(R.string.feat_progress_desc),
            settings.progressEnabled,
        ) {
            AppSettings.edit { copy(progressEnabled = it) }
            needsAccess(it)
        }
        HorizontalDivider()
        SettingSwitch(stringResource(R.string.feat_music), accessDesc(R.string.feat_music_desc), settings.musicEnabled) {
            AppSettings.edit { copy(musicEnabled = it) }
            needsAccess(it)
        }
        HorizontalDivider()
        SettingSwitch(
            stringResource(R.string.feat_charge),
            stringResource(R.string.feat_charge_desc),
            settings.chargeEnabled,
        ) { AppSettings.edit { copy(chargeEnabled = it) } }
        HorizontalDivider()
        SettingSwitch(stringResource(R.string.feat_notif), accessDesc(R.string.feat_notif_desc), settings.notifEnabled) {
            AppSettings.edit { copy(notifEnabled = it) }
            needsAccess(it)
        }
        SettingSlider(
            stringResource(R.string.feat_notif_seconds, settings.notifSeconds),
            settings.notifSeconds,
            2..10,
        ) { AppSettings.edit { copy(notifSeconds = it) } }
        ChooseRow(
            stringResource(R.string.feat_blocked_apps),
            stringResource(R.string.feat_blocked_apps_desc, settings.notifBlockedApps.size),
        ) { dialog = DIALOG_BLOCKED_APPS }
        HorizontalDivider()
        SettingSwitch(stringResource(R.string.feat_ram), stringResource(R.string.feat_ram_desc), settings.ramEnabled) {
            AppSettings.edit { copy(ramEnabled = it) }
        }
        HorizontalDivider()
        SettingSwitch(stringResource(R.string.feat_lunar), stringResource(R.string.feat_lunar_desc), settings.lunarEnabled) {
            AppSettings.edit { copy(lunarEnabled = it) }
        }
        if (settings.lunarEnabled) {
            SettingSlider(
                stringResource(R.string.feat_lunar_swap, swapLabel(settings.lunarSwapSeconds)),
                settings.lunarSwapSeconds,
                10..120,
            ) { AppSettings.edit { copy(lunarSwapSeconds = it) } }
        }
        HorizontalDivider()
        SettingSwitch(stringResource(R.string.feat_db), stringResource(R.string.feat_db_desc), settings.dbEnabled) { on ->
            when {
                !on -> AppSettings.edit { copy(dbEnabled = false) }
                NoiseSource.hasPermission(context) -> {
                    AppSettings.edit { copy(dbEnabled = true) }
                    OverlayService.refresh(context)
                }
                else -> micLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
        if (settings.dbEnabled) {
            if (running && !micActive) {
                Text(
                    stringResource(R.string.feat_db_inactive),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            SettingSlider(
                stringResource(R.string.feat_db_calibration, settings.dbCalibration),
                settings.dbCalibration,
                -30..30,
            ) { AppSettings.edit { copy(dbCalibration = it) } }
        }
        HorizontalDivider()
        SettingSwitch(
            stringResource(R.string.feat_weather),
            stringResource(R.string.feat_weather_desc),
            settings.weatherEnabled,
        ) { on ->
            AppSettings.edit { copy(weatherEnabled = on) }
            if (on && settings.weatherLat.isEmpty()) dialog = DIALOG_WEATHER_PLACE
        }
        ChooseRow(
            stringResource(
                R.string.feat_weather_place,
                settings.weatherPlace.ifEmpty { stringResource(R.string.feat_weather_place_none) },
            ),
            "",
            R.string.feat_weather_choose,
        ) { dialog = DIALOG_WEATHER_PLACE }
        HorizontalDivider()
        SettingSwitch(stringResource(R.string.feat_dual), stringResource(R.string.feat_dual_desc), settings.dualIsland) {
            AppSettings.edit { copy(dualIsland = it) }
        }
    }

    SectionCard {
        Text(stringResource(R.string.capsule_section), style = MaterialTheme.typography.labelLarge)
        SettingSwitch(
            stringResource(R.string.capsule_enable),
            accessDesc(R.string.capsule_enable_desc),
            settings.capsuleEnabled,
        ) { on ->
            AppSettings.edit { copy(capsuleEnabled = on) }
            if (!on) CapsuleMirror.clearAll(context)
            needsAccess(on)
            if (on && notifAccess && settings.capsuleApps.isEmpty()) dialog = DIALOG_CAPSULE_APPS
        }
        ChooseRow(
            stringResource(R.string.capsule_apps, settings.capsuleApps.size),
            stringResource(R.string.capsule_apps_desc),
        ) { dialog = DIALOG_CAPSULE_APPS }
        HorizontalDivider()
        Text(stringResource(R.string.capsule_mode), style = MaterialTheme.typography.bodyMedium)
        CapsuleModeRow(R.string.capsule_mode_auto, settings.capsuleMode == CapsuleMirror.MODE_AUTO) {
            AppSettings.edit { copy(capsuleMode = CapsuleMirror.MODE_AUTO) }
        }
        CapsuleModeRow(R.string.capsule_mode_honor, settings.capsuleMode == CapsuleMirror.MODE_HONOR) {
            AppSettings.edit { copy(capsuleMode = CapsuleMirror.MODE_HONOR) }
        }
        CapsuleModeRow(R.string.capsule_mode_live, settings.capsuleMode == CapsuleMirror.MODE_LIVE) {
            AppSettings.edit { copy(capsuleMode = CapsuleMirror.MODE_LIVE) }
        }
        SettingSlider(
            stringResource(R.string.capsule_seconds, settings.capsuleSeconds),
            settings.capsuleSeconds,
            3..30,
        ) { AppSettings.edit { copy(capsuleSeconds = it) } }
        SettingSwitch(
            stringResource(R.string.capsule_hide_text),
            stringResource(R.string.capsule_hide_text_desc),
            settings.capsuleHideText,
        ) { AppSettings.edit { copy(capsuleHideText = it) } }
        HorizontalDivider()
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
        OutlinedButton(onClick = { CapsuleMirror.sendTest(context) }) {
            Text(stringResource(R.string.capsule_test))
        }
        if (LiveUpdate.supported()) {
            OutlinedButton(onClick = { LiveUpdate.openSettings(context) }) {
                Text(stringResource(R.string.capsule_live_settings))
            }
        }
        if (capsuleStatus.isNotEmpty()) {
            Text(capsuleStatus, style = MaterialTheme.typography.bodySmall)
        }
    }

    SectionCard {
        SettingSwitch(stringResource(R.string.lock_title), stringResource(R.string.lock_desc), settings.touchLock) {
            AppSettings.edit { copy(touchLock = it) }
        }
        if (settings.touchLock) {
            Text(stringResource(R.string.lock_types), style = MaterialTheme.typography.labelLarge)
            LockRow(R.string.lock_music, settings.lockMusic) { AppSettings.edit { copy(lockMusic = it) } }
            LockRow(R.string.lock_call, settings.lockCall) { AppSettings.edit { copy(lockCall = it) } }
            LockRow(R.string.lock_progress, settings.lockProgress) { AppSettings.edit { copy(lockProgress = it) } }
            LockRow(R.string.lock_notif, settings.lockNotif) { AppSettings.edit { copy(lockNotif = it) } }
            LockRow(R.string.lock_charge, settings.lockCharge) { AppSettings.edit { copy(lockCharge = it) } }
            LockRow(R.string.lock_ram, settings.lockRam) { AppSettings.edit { copy(lockRam = it) } }
            LockRow(R.string.lock_db, settings.lockDb) { AppSettings.edit { copy(lockDb = it) } }
        }
    }

    SectionCard {
        SettingSwitch(
            stringResource(R.string.popup_title),
            accessDesc(R.string.popup_desc),
            settings.popupBlock,
        ) { on ->
            when {
                !on -> AppSettings.edit { copy(popupBlock = false) }
                !notifAccess -> openPermissions()
                // The consequence must be accepted every time before this is switched on.
                else -> dialog = DIALOG_POPUP_WARNING
            }
        }
        ChooseRow(
            stringResource(R.string.popup_apps, settings.popupApps.size),
            stringResource(R.string.popup_apps_desc),
        ) { dialog = DIALOG_POPUP_APPS }
        if (settings.popupBlock && settings.popupApps.isEmpty()) {
            Text(
                stringResource(R.string.popup_no_apps),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
            )
        }
    }

    SectionCard {
        Text(stringResource(R.string.feat_section_behavior), style = MaterialTheme.typography.labelLarge)
        SettingSwitch(
            stringResource(R.string.feat_fullscreen),
            stringResource(R.string.feat_fullscreen_desc),
            settings.hideInFullscreen,
        ) { AppSettings.edit { copy(hideInFullscreen = it) } }
        HorizontalDivider()
        SettingSwitch(
            stringResource(R.string.feat_in_call),
            stringResource(R.string.feat_in_call_desc),
            settings.hideInCall,
        ) { AppSettings.edit { copy(hideInCall = it) } }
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

    when (dialog) {
        DIALOG_POPUP_WARNING -> AlertDialog(
            onDismissRequest = { dialog = DIALOG_NONE },
            title = { Text(stringResource(R.string.popup_warn_title)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.popup_warn_body))
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    AppSettings.edit { copy(popupBlock = true, popupAck = true) }
                    dialog = if (settings.popupApps.isEmpty()) DIALOG_POPUP_APPS else DIALOG_NONE
                }) { Text(stringResource(R.string.popup_warn_ok)) }
            },
            dismissButton = {
                TextButton(onClick = { dialog = DIALOG_NONE }) { Text(stringResource(R.string.cancel)) }
            },
        )
        DIALOG_POPUP_APPS -> AppPickerDialog(
            title = stringResource(R.string.popup_title),
            selected = settings.popupApps,
            onChange = { AppSettings.edit { copy(popupApps = it) } },
            onClose = { dialog = DIALOG_NONE },
        )
        DIALOG_WEATHER_PLACE -> PlacePickerDialog(
            onPick = { place ->
                AppSettings.edit {
                    copy(
                        weatherPlace = place.name,
                        weatherLat = "%.4f".format(java.util.Locale.US, place.latitude),
                        weatherLon = "%.4f".format(java.util.Locale.US, place.longitude),
                    )
                }
                dialog = DIALOG_NONE
            },
            onClose = { dialog = DIALOG_NONE },
        )
        DIALOG_CAPSULE_APPS -> AppPickerDialog(
            title = stringResource(R.string.capsule_apps_title),
            selected = settings.capsuleApps,
            onChange = { AppSettings.edit { copy(capsuleApps = it) } },
            onClose = { dialog = DIALOG_NONE },
        )
        DIALOG_BLOCKED_APPS -> AppPickerDialog(
            title = stringResource(R.string.feat_blocked_apps),
            selected = settings.notifBlockedApps,
            onChange = { AppSettings.edit { copy(notifBlockedApps = it) } },
            onClose = { dialog = DIALOG_NONE },
        )
    }
}

@Composable
private fun ChooseRow(title: String, description: String, button: Int = R.string.feat_choose, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            if (description.isNotEmpty()) {
                Text(
                    description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        OutlinedButton(onClick = onClick) { Text(stringResource(button)) }
    }
}

@Composable
private fun CapsuleModeRow(title: Int, selected: Boolean, onSelect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onSelect),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.RadioButton(selected = selected, onClick = onSelect)
        Text(stringResource(title), style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun LockRow(title: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(title), style = MaterialTheme.typography.bodyMedium)
        androidx.compose.material3.Switch(checked = checked, onCheckedChange = onChange)
    }
}

/** Searches a place by name (Open-Meteo geocoding) so no location permission is needed. */
@Composable
private fun PlacePickerDialog(onPick: (WeatherSource.Place) -> Unit, onClose: () -> Unit) {
    var query by remember { androidx.compose.runtime.mutableStateOf("") }
    var results by remember { androidx.compose.runtime.mutableStateOf<List<WeatherSource.Place>?>(null) }
    var searching by remember { androidx.compose.runtime.mutableStateOf(false) }
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.feat_weather_choose)) },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.cancel)) } },
        text = {
            Column {
                androidx.compose.material3.OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    label = { Text(stringResource(R.string.weather_search_hint)) },
                    modifier = Modifier.fillMaxWidth(),
                )
                TextButton(
                    enabled = query.isNotBlank() && !searching,
                    onClick = {
                        searching = true
                        scope.launch {
                            results = WeatherSource.search(query)
                            searching = false
                        }
                    },
                ) { Text(stringResource(if (searching) R.string.weather_searching else R.string.weather_search)) }
                val list = results
                if (list != null && list.isEmpty()) {
                    Text(stringResource(R.string.weather_no_result), style = MaterialTheme.typography.bodySmall)
                }
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    for (place in list.orEmpty()) {
                        Column(
                            Modifier.fillMaxWidth().clickable { onPick(place) }.padding(vertical = 8.dp),
                        ) {
                            Text(place.name, style = MaterialTheme.typography.bodyLarge)
                            if (place.detail.isNotEmpty()) {
                                Text(
                                    place.detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
    )
}

/** "45 giây", "1 phút 30 giây", "2 phút". */
private fun swapLabel(seconds: Int): String {
    val m = seconds / 60
    val sec = seconds % 60
    return when {
        m == 0 -> "$sec giây"
        sec == 0 -> "$m phút"
        else -> "$m phút $sec giây"
    }
}
