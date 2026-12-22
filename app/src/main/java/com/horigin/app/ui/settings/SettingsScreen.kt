package com.horigin.app.ui.settings

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.horigin.app.R
import com.horigin.app.capsule.CapsuleLook
import com.horigin.app.capsule.CapsuleMirror
import com.horigin.app.capsule.LiveUpdate
import com.horigin.app.core.AppSettings
import com.horigin.app.core.OtaUpdater
import com.horigin.app.core.SettingsData
import com.horigin.app.overlay.DropCard
import com.horigin.app.overlay.HonorGlass
import com.horigin.app.ui.common.AppPickerDialog
import com.horigin.app.ui.common.CardTitle
import com.horigin.app.ui.common.SectionCard
import com.horigin.app.ui.common.Segments
import com.horigin.app.ui.common.SettingSlider
import com.horigin.app.ui.common.SettingSwitch
import com.horigin.app.sources.WeatherSource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import kotlinx.coroutines.launch

private const val TEST_DELAY_MS = 3_000L

private val testStyles = listOf(
    R.string.look_try_message to CapsuleLook.Style.MESSAGE,
    R.string.look_try_call to CapsuleLook.Style.CALL,
    R.string.look_try_progress to CapsuleLook.Style.PROGRESS,
)

@Composable
fun SettingsScreen(settings: SettingsData, listenerConnected: Boolean, resumeTick: Int) {
    ExtrasCard(settings)
    if (DropCard.supported) DropCardSettings(settings, resumeTick)
    LookCard(settings)
    MessageCard(settings)
    WeatherCard(settings)
    MechanismCard(listenerConnected, resumeTick)
    SectionCard {
        CardTitle(stringResource(R.string.app_theme))
        Segments(
            listOf(R.string.app_theme_system, R.string.app_theme_light, R.string.app_theme_dark).map { stringResource(it) },
            settings.theme,
            Modifier.padding(top = 10.dp),
        ) { AppSettings.edit { copy(theme = it) } }
    }
    AboutCard()
}

/** Drop card: switch, overlay permission, app list and the way to each app's banner setting. */
@Composable
private fun DropCardSettings(settings: SettingsData, resumeTick: Int) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val allowed = remember(resumeTick) { DropCard.canDraw(context) }
    val failure by DropCard.failure.collectAsState()
    var picking by remember { mutableStateOf(false) }
    val log by CapsuleMirror.cardLog.collectAsState()
    // The permission may have been given a moment ago in the phone's settings.
    LaunchedEffect(resumeTick, settings.dropEnabled) { DropCard.standBy(appContext, settings.capsuleEnabled && settings.dropEnabled) }
    val banners by CapsuleMirror.bannerOverCard.collectAsState()
    val askPermission = {
        val direct = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.fromParts("package", context.packageName, null))
        if (!context.tryStart(direct)) context.tryStart(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
    }
    SectionCard {
        CardTitle(stringResource(R.string.drop_title))
        SettingSwitch(
            title = stringResource(R.string.drop_switch),
            description = stringResource(R.string.drop_switch_desc),
            checked = settings.dropEnabled,
        ) { on ->
            AppSettings.edit(onSaved = { CapsuleMirror.onLookChanged(appContext) }) { copy(dropEnabled = on) }
            if (on && !allowed) askPermission() else if (on && settings.dropApps.isEmpty() && !settings.dropAllApps) picking = true
        }
        if (settings.dropEnabled) {
            if (!allowed) {
                Hint(stringResource(R.string.drop_need_overlay))
                Button(onClick = { askPermission() }) { Text(stringResource(R.string.drop_grant)) }
            }
            FilledTonalButton(
                enabled = allowed,
                onClick = {
                    CapsuleMirror.sendTest(context, CapsuleLook.Style.MESSAGE, TEST_DELAY_MS)
                    Toast.makeText(context, R.string.look_try_hint, Toast.LENGTH_SHORT).show()
                },
            ) { Text(stringResource(R.string.drop_try)) }
            failure?.let { Hint(stringResource(R.string.drop_error, it)) }
            if (DropCard.blurred == false) Hint(stringResource(R.string.drop_no_blur))
            Text(stringResource(R.string.drop_glass), Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodyMedium)
            Segments(
                listOf(R.string.drop_glass_clear, R.string.drop_glass_medium, R.string.drop_glass_milky).map { stringResource(it) },
                settings.dropGlass,
                Modifier.padding(vertical = 8.dp),
            ) {
                AppSettings.edit { copy(dropGlass = it) }
                // An open card keeps the glass it was made with; the next one gets the new choice.
                DropCard.hide(animated = false)
            }
            if (settings.dropGlass == 0) {
                when (HonorGlass.state) {
                    HonorGlass.OK -> Hint(stringResource(R.string.drop_lens_ok))
                    HonorGlass.FAILED -> Hint(stringResource(R.string.drop_lens_failed, HonorGlass.failure))
                }
            }
            SettingSwitch(
                title = stringResource(R.string.drop_all),
                description = stringResource(R.string.drop_all_desc),
                checked = settings.dropAllApps,
            ) { on -> AppSettings.edit { copy(dropAllApps = on) } }
            if (!settings.dropAllApps) {
                OutlinedButton(onClick = { picking = true }) {
                    Text(stringResource(R.string.drop_pick, settings.dropApps.size))
                }
            }
            if (settings.dropApps.isEmpty() && !settings.dropAllApps) {
                Hint(stringResource(R.string.drop_none))
            } else {
                Hint(stringResource(R.string.drop_banner_hint))
                for ((pkg, channel) in banners) {
                    if (pkg in settings.dropBannerDone) continue
                    val name = remember(pkg) { CapsuleMirror.resolveAppLabel(context, pkg).ifEmpty { pkg } }
                    Row {
                        TextButton(
                            onClick = {
                                val ofApp = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
                                val ofChannel = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                                    .putExtra(Settings.EXTRA_APP_PACKAGE, pkg).putExtra(Settings.EXTRA_CHANNEL_ID, channel)
                                if (channel.isEmpty() || !context.tryStart(ofChannel)) context.tryStart(ofApp)
                            },
                            modifier = Modifier.weight(1f),
                        ) { Text(stringResource(R.string.drop_banner_open, name)) }
                        TextButton(onClick = { AppSettings.edit { copy(dropBannerDone = dropBannerDone + pkg) } }) {
                            Text(stringResource(R.string.drop_banner_done))
                        }
                    }
                }
            }
            if (log.isNotEmpty()) {
                Text(stringResource(R.string.drop_log_title), Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodyMedium)
                log.forEach { Hint(it) }
            }
        }
    }
    if (picking) {
        AppPickerDialog(
            title = stringResource(R.string.drop_title),
            allApps = false,
            selected = settings.dropApps,
            blocked = emptySet(),
            onUpdate = { _, selected, _ -> AppSettings.edit { copy(dropApps = selected) } },
            onClose = { picking = false },
        )
    }
}

private fun Context.tryStart(intent: Intent): Boolean = try {
    startActivity(intent)
    true
} catch (_: RuntimeException) {
    false
}

private val timerChoices = listOf(5, 10, 15, 30, 60)

/** Pin a note on the capsule, and a timer that the system counts down on the chip. */
@Composable
private fun ExtrasCard(settings: SettingsData) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    var note by remember { mutableStateOf("") }
    var label by remember { mutableStateOf("") }
    SectionCard {
        CardTitle(stringResource(R.string.extras_title))
        if (settings.pinnedNote.isNotEmpty()) {
            Row {
                Text(
                    stringResource(R.string.pin_now, settings.pinnedNote),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f).padding(top = 12.dp),
                )
                TextButton(onClick = { com.horigin.app.capsule.IslandExtras.unpin(appContext) }) {
                    Text(stringResource(R.string.pin_clear))
                }
            }
        }
        OutlinedTextField(
            value = note,
            onValueChange = { note = it },
            singleLine = true,
            label = { Text(stringResource(R.string.pin_hint)) },
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
        FilledTonalButton(
            enabled = note.isNotBlank(),
            onClick = {
                com.horigin.app.capsule.IslandExtras.pin(appContext, note)
                note = ""
            },
        ) { Text(stringResource(R.string.pin_do)) }
        Hint(stringResource(R.string.pin_desc))
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        val running = settings.timerEndMs > System.currentTimeMillis()
        if (running) {
            val at = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT).format(java.util.Date(settings.timerEndMs))
            Text(stringResource(R.string.timer_running, settings.timerLabel, at), style = MaterialTheme.typography.bodyMedium)
            OutlinedButton(onClick = { com.horigin.app.capsule.IslandExtras.cancelTimer(appContext) }) {
                Text(stringResource(R.string.timer_cancel))
            }
        } else {
            OutlinedTextField(
                value = label,
                onValueChange = { label = it },
                singleLine = true,
                label = { Text(stringResource(R.string.timer_hint)) },
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                for (m in timerChoices) {
                    TextButton(onClick = {
                        com.horigin.app.capsule.IslandExtras.startTimer(appContext, m, label)
                        label = ""
                    }) { Text(stringResource(R.string.timer_minutes, m)) }
                }
            }
        }
    }
}

@Composable
private fun WeatherCard(settings: SettingsData) {
    var picking by remember { mutableStateOf(false) }
    SectionCard {
        SettingSwitch(
            title = stringResource(R.string.feat_weather),
            description = stringResource(R.string.feat_weather_desc),
            checked = settings.weatherEnabled,
        ) { on ->
            AppSettings.edit { copy(weatherEnabled = on) }
            if (on && settings.weatherLat.isEmpty()) picking = true
        }
        Row {
            Text(
                stringResource(
                    R.string.feat_weather_place,
                    settings.weatherPlace.ifEmpty { stringResource(R.string.feat_weather_place_none) },
                ),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f).padding(top = 12.dp),
            )
            TextButton(onClick = { picking = true }) { Text(stringResource(R.string.feat_weather_choose)) }
        }
    }
    if (picking) {
        PlacePickerDialog(
            onPick = { place ->
                AppSettings.edit {
                    copy(
                        weatherEnabled = true,
                        weatherPlace = place.name,
                        weatherLat = "%.4f".format(java.util.Locale.US, place.latitude),
                        weatherLon = "%.4f".format(java.util.Locale.US, place.longitude),
                    )
                }
                picking = false
            },
            onClose = { picking = false },
        )
    }
}

/** Searches a place by name (Open-Meteo geocoding) so no location permission is needed. */
@Composable
private fun PlacePickerDialog(onPick: (WeatherSource.Place) -> Unit, onClose: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<WeatherSource.Place>?>(null) }
    var searching by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.feat_weather_choose)) },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.weather_cancel)) } },
        text = {
            Column {
                OutlinedTextField(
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
                        Column(Modifier.fillMaxWidth().clickable { onPick(place) }.padding(vertical = 8.dp)) {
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

@Composable
private fun MessageCard(settings: SettingsData) {
    SectionCard {
        CardTitle(stringResource(R.string.settings_messages))
        Spacer(Modifier.height(8.dp))
        SettingSlider(
            stringResource(R.string.capsule_seconds, settings.capsuleSeconds),
            settings.capsuleSeconds,
            3..30,
        ) { AppSettings.edit { copy(capsuleSeconds = it) } }
        SettingSwitch(
            title = stringResource(R.string.look_subtitles),
            description = stringResource(R.string.look_subtitles_desc),
            checked = settings.capsuleSubtitles,
            enabled = settings.capsuleRich,
        ) { AppSettings.edit { copy(capsuleSubtitles = it) } }
        SettingSwitch(
            title = stringResource(R.string.capsule_hide_text),
            description = stringResource(R.string.capsule_hide_text_desc),
            checked = settings.capsuleHideText,
        ) { AppSettings.edit { copy(capsuleHideText = it) } }
    }
}

@Composable
private fun LookCard(settings: SettingsData) {
    val context = LocalContext.current
    val appContext = context.applicationContext
    val status by CapsuleMirror.status.collectAsState()
    SectionCard {
        CardTitle(stringResource(R.string.look_section))
        Spacer(Modifier.height(6.dp))
        SettingSwitch(
            title = stringResource(R.string.look_rich),
            description = stringResource(R.string.look_rich_desc),
            checked = settings.capsuleRich,
        ) {
            AppSettings.edit(onSaved = { CapsuleMirror.onLookChanged(appContext) }) { copy(capsuleRich = it) }
        }
        if (settings.capsuleRich) {
            SettingSwitch(
                title = stringResource(R.string.look_experimental),
                description = stringResource(R.string.look_experimental_desc),
                checked = settings.capsuleExperimental,
            ) {
                AppSettings.edit(onSaved = { CapsuleMirror.onLookChanged(appContext) }) { copy(capsuleExperimental = it) }
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Hint(stringResource(R.string.look_try))
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for ((label, style) in testStyles) {
                TextButton(onClick = {
                    CapsuleMirror.sendTest(context, style, TEST_DELAY_MS)
                    Toast.makeText(context, R.string.look_try_hint, Toast.LENGTH_SHORT).show()
                }) { Text(stringResource(label)) }
            }
        }
        if (status.isNotEmpty()) Hint(status)
    }
}

@Composable
private fun MechanismCard(listenerConnected: Boolean, resumeTick: Int) {
    val context = LocalContext.current
    val postedCount by CapsuleMirror.postedCount.collectAsState()
    val liveAllowed = remember(resumeTick) { LiveUpdate.canPost(context) }
    SectionCard {
        CardTitle(stringResource(R.string.capsule_mode))
        Spacer(Modifier.height(6.dp))
        Hint(
            stringResource(
                R.string.capsule_device_live,
                stringResource(
                    when (liveAllowed) {
                        true -> R.string.capsule_live_allowed
                        false -> R.string.capsule_live_blocked
                        null -> R.string.capsule_live_unsupported
                    },
                ),
            ),
        )
        Hint(
            stringResource(
                R.string.capsule_listener_status,
                stringResource(if (listenerConnected) R.string.capsule_listener_ok else R.string.capsule_listener_off),
                postedCount,
            ),
        )
        if (LiveUpdate.supported()) {
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { LiveUpdate.openSettings(context) }) {
                Text(stringResource(R.string.capsule_live_settings))
            }
        }
    }
}

@Composable
private fun AboutCard() {
    val context = LocalContext.current
    val activity = context as? Activity
    val info = remember { context.packageManager.getPackageInfo(context.packageName, 0) }
    val otaState by OtaUpdater.state.collectAsState()

    SectionCard {
        CardTitle(stringResource(R.string.about_notes_title))
        Text(
            stringResource(R.string.about_version, info.versionName.orEmpty()),
            Modifier.padding(vertical = 6.dp),
            style = MaterialTheme.typography.bodyMedium,
        )
        when (val st = otaState) {
            is OtaUpdater.UiState.Checking -> Hint(stringResource(R.string.ota_checking))
            is OtaUpdater.UiState.UpToDate -> Hint(stringResource(R.string.ota_up_to_date, st.currentVersion))
            is OtaUpdater.UiState.Available -> {
                Text(
                    stringResource(R.string.ota_available_badge, st.info.version),
                    Modifier.padding(vertical = 2.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            is OtaUpdater.UiState.Error -> {
                Text(
                    st.message,
                    Modifier.padding(vertical = 2.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }
            else -> Unit
        }
        Spacer(Modifier.height(6.dp))
        val available = (otaState as? OtaUpdater.UiState.Available)?.info
        if (available != null && activity != null) {
            Button(
                onClick = { OtaUpdater.startUpdate(activity, available) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.ota_update_now))
            }
        } else {
            FilledTonalButton(
                enabled = otaState !is OtaUpdater.UiState.Checking && otaState !is OtaUpdater.UiState.Downloading,
                onClick = { OtaUpdater.checkManual(context) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.ota_check))
            }
        }
        Spacer(Modifier.height(8.dp))
        Hint(stringResource(R.string.about_note_native))
        Hint(stringResource(R.string.about_note_tray))
        Hint(stringResource(R.string.about_note_privacy))
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        Modifier.padding(vertical = 2.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
