package com.horigin.app.ui.settings

import android.app.Activity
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
import com.horigin.app.capsule.HonorCapsule
import com.horigin.app.capsule.LiveUpdate
import com.horigin.app.core.AppSettings
import com.horigin.app.core.OtaUpdater
import com.horigin.app.core.SettingsData
import com.horigin.app.ui.common.CardTitle
import com.horigin.app.ui.common.SectionCard
import com.horigin.app.ui.common.Segments
import com.horigin.app.ui.common.SettingSlider
import com.horigin.app.ui.common.SettingSwitch

private const val TEST_DELAY_MS = 3_000L

private val testStyles = listOf(
    R.string.look_try_message to CapsuleLook.Style.MESSAGE,
    R.string.look_try_call to CapsuleLook.Style.CALL,
    R.string.look_try_progress to CapsuleLook.Style.PROGRESS,
)

@Composable
fun SettingsScreen(settings: SettingsData, listenerConnected: Boolean, resumeTick: Int) {
    LookCard(settings)
    MessageCard(settings)
    MechanismCard(settings, listenerConnected, resumeTick)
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
    val status by CapsuleMirror.status.collectAsState()
    SectionCard {
        CardTitle(stringResource(R.string.look_section))
        Spacer(Modifier.height(8.dp))
        Text(
            stringResource(R.string.island_style_label),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Segments(
            listOf(stringResource(R.string.island_style_black), stringResource(R.string.island_style_glass)),
            if (settings.islandGlass) 1 else 0,
            Modifier.padding(top = 6.dp, bottom = 4.dp),
        ) { AppSettings.edit { copy(islandGlass = it == 1) } }
        Hint(stringResource(R.string.island_style_desc))

        HorizontalDivider(Modifier.padding(vertical = 10.dp))
        SettingSwitch(
            title = stringResource(R.string.look_rich),
            description = stringResource(R.string.look_rich_desc),
            checked = settings.capsuleRich,
        ) { AppSettings.edit { copy(capsuleRich = it) } }
        if (settings.capsuleRich) {
            SettingSwitch(
                title = stringResource(R.string.look_experimental),
                description = stringResource(R.string.look_experimental_desc),
                checked = settings.capsuleExperimental,
            ) { AppSettings.edit { copy(capsuleExperimental = it) } }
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
private fun MechanismCard(settings: SettingsData, listenerConnected: Boolean, resumeTick: Int) {
    val context = LocalContext.current
    val postedCount by CapsuleMirror.postedCount.collectAsState()
    val honorApi = remember { HonorCapsule.available() }
    val liveAllowed = remember(resumeTick) { LiveUpdate.canPost(context) }
    SectionCard {
        CardTitle(stringResource(R.string.capsule_mode))
        Segments(
            listOf(R.string.capsule_mode_auto, R.string.capsule_mode_honor, R.string.capsule_mode_live).map { stringResource(it) },
            settings.capsuleMode,
            Modifier.padding(vertical = 10.dp),
        ) { AppSettings.edit { copy(capsuleMode = it) } }
        Hint(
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
            stringResource(R.string.about_version, info.versionName.orEmpty(), info.longVersionCode.toInt()),
            Modifier.padding(vertical = 6.dp),
            style = MaterialTheme.typography.bodyMedium,
        )
        when (val st = otaState) {
            is OtaUpdater.UiState.Checking -> Hint(stringResource(R.string.ota_checking))
            is OtaUpdater.UiState.UpToDate -> Hint(stringResource(R.string.ota_up_to_date, st.currentVersion))
            is OtaUpdater.UiState.Available -> {
                val verLabel = if (st.info.buildCode > 0) "${st.info.version} (build ${st.info.buildCode})" else st.info.version
                Text(
                    stringResource(R.string.ota_available_badge, verLabel),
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
