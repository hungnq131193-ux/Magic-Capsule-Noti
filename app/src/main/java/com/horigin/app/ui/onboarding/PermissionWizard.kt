package com.horigin.app.ui.onboarding

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.horigin.app.R
import com.horigin.app.capsule.CapsuleMirror
import com.horigin.app.capsule.HonorCapsule
import com.horigin.app.capsule.LiveUpdate
import com.horigin.app.core.AppSettings
import com.horigin.app.core.Lang
import com.horigin.app.core.OtaUpdater
import com.horigin.app.core.PermissionChecker
import com.horigin.app.core.SettingsData
import com.horigin.app.oem.OemIntents
import com.horigin.app.overlay.DropCard
import com.horigin.app.sources.NotifListener
import com.horigin.app.ui.common.CardDivider
import com.horigin.app.ui.common.CardTitle
import com.horigin.app.ui.common.GlassButton
import com.horigin.app.ui.common.HintText
import com.horigin.app.ui.common.SectionCard
import com.horigin.app.ui.common.Segments
import com.horigin.app.ui.common.StatusPill

@SuppressLint("BatteryLife") // Background exemption keeps NotificationListenerService responsive on MagicOS.
@Composable
fun PermissionWizard(settings: SettingsData, listenerConnected: Boolean, resumeTick: Int) {
    val context = LocalContext.current
    var localTick by remember { mutableIntStateOf(0) }
    val key = resumeTick + localTick
    val pkgUri = Uri.fromParts("package", context.packageName, null)

    val notifAccess = remember(key, listenerConnected) { PermissionChecker.hasNotificationAccess(context) }
    val post = remember(key) { PermissionChecker.canPostNotifications(context) }
    val battery = remember(key) { PermissionChecker.ignoresBatteryOptimizations(context) }
    val overlay = remember(key) { PermissionChecker.canDrawOverlays(context) }
    val needsOverlay = settings.gripEnabled || settings.dropEnabled && DropCard.supported
    val honorApi = remember { HonorCapsule.available() }
    val liveAllowed = remember(key) { LiveUpdate.canPost(context) }
    val postLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { localTick++ }

    val coreReady = notifAccess && post && (!needsOverlay || overlay)

    // Card 1: All permissions & background launch items in one clean, scannable checklist card.
    SectionCard {
        CardTitle(stringResource(R.string.perm_card_title)) {
            StatusPill(
                text = stringResource(if (coreReady) R.string.perm_all_ready else R.string.perm_need_setup),
                ok = coreReady,
            )
        }
        Spacer(Modifier.height(4.dp))

        PermissionRow(
            title = stringResource(R.string.perm_notif),
            description = stringResource(R.string.perm_notif_desc),
            granted = notifAccess,
            actionLabel = stringResource(if (notifAccess) R.string.perm_open else R.string.perm_grant_action),
            onAction = { OemIntents.startOrDetails(context, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) },
        )
        if (!notifAccess) {
            HintText(stringResource(R.string.perm_notif_restricted))
            TextButton(
                onClick = { OemIntents.openAppDetails(context) },
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp),
            ) {
                Text(stringResource(R.string.perm_open_app_info), fontSize = 12.sp)
            }
        }

        CardDivider()

        PermissionRow(
            title = stringResource(R.string.perm_post),
            description = stringResource(R.string.perm_post_desc),
            granted = post,
            actionLabel = stringResource(if (post) R.string.perm_open else R.string.perm_grant_action),
            onAction = {
                if (Build.VERSION.SDK_INT >= 33 && !post) {
                    postLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    OemIntents.openAppDetails(context)
                }
            },
        )

        CardDivider()

        PermissionRow(
            title = stringResource(R.string.perm_overlay),
            description = stringResource(R.string.perm_overlay_desc),
            granted = if (overlay) true else if (needsOverlay) false else null,
            badgeOverride = if (!overlay && !needsOverlay) stringResource(R.string.perm_optional) else null,
            actionLabel = stringResource(if (overlay) R.string.perm_open else R.string.perm_grant_action),
            onAction = { OemIntents.openOverlaySettings(context) },
        )

        CardDivider()

        val capsuleOk = liveAllowed ?: if (honorApi) null else false
        PermissionRow(
            title = stringResource(R.string.perm_system_capsule),
            description = stringResource(R.string.perm_system_capsule_desc),
            granted = capsuleOk,
            actionLabel = stringResource(R.string.perm_open),
            onAction = {
                if (LiveUpdate.supported()) LiveUpdate.openSettings(context) else OemIntents.openSystemNotificationSettings(context)
            },
        )

        CardDivider()

        PermissionRow(
            title = stringResource(R.string.perm_battery),
            description = stringResource(R.string.perm_battery_desc),
            granted = battery,
            actionLabel = null,
            onAction = null,
        )
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GlassButton(
                onClick = { OemIntents.startOrDetails(context, Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri)) },
                modifier = Modifier.weight(1f),
            ) { Text(stringResource(R.string.perm_battery_btn), maxLines = 1) }
            GlassButton(
                onClick = { OemIntents.openAutoStart(context) },
                modifier = Modifier.weight(1f),
            ) { Text(stringResource(R.string.perm_autostart_btn), maxLines = 1) }
        }
    }

    // Card 2: Runtime connection status + App Theme.
    ConnectionAndThemeCard(settings, listenerConnected, liveAllowed)

    // Card 3: Version & GitHub OTA updater.
    AboutAndOtaCard()
}

@Composable
private fun PermissionRow(
    title: String,
    description: String,
    granted: Boolean?,
    badgeOverride: String? = null,
    actionLabel: String?,
    onAction: (() -> Unit)?,
) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    fontSize = 14.5.sp,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(8.dp))
                StatusPill(
                    text = badgeOverride ?: stringResource(
                        when (granted) {
                            true -> R.string.perm_granted
                            false -> R.string.perm_missing
                            null -> R.string.perm_manual
                        },
                    ),
                    ok = granted,
                )
            }
            Spacer(Modifier.height(2.dp))
            Text(
                description,
                fontSize = 12.sp,
                lineHeight = 16.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (actionLabel != null && onAction != null) {
            Spacer(Modifier.width(10.dp))
            if (granted == false) {
                Button(
                    onClick = onAction,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) { Text(actionLabel, fontSize = 12.5.sp, maxLines = 1) }
            } else {
                GlassButton(
                    onClick = onAction,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                ) { Text(actionLabel, fontSize = 12.5.sp, maxLines = 1) }
            }
        }
    }
}

@Composable
private fun ConnectionAndThemeCard(
    settings: SettingsData,
    listenerConnected: Boolean,
    liveAllowed: Boolean?,
) {
    val context = LocalContext.current
    val postedCount by CapsuleMirror.postedCount.collectAsState()

    SectionCard {
        CardTitle(stringResource(R.string.capsule_mode))
        HintText(
            stringResource(
                R.string.capsule_listener_status,
                stringResource(if (listenerConnected) R.string.capsule_listener_ok else R.string.capsule_listener_off),
                postedCount,
            ),
        )
        HintText(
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
        Row(
            Modifier.padding(top = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!listenerConnected) {
                GlassButton(onClick = { NotifListener.ensureBound(context, force = true) }) {
                    Text(stringResource(R.string.home_reconnect))
                }
            }
            if (LiveUpdate.supported()) {
                GlassButton(onClick = { LiveUpdate.openSettings(context) }) {
                    Text(stringResource(R.string.capsule_live_settings))
                }
            }
        }

        CardDivider()

        if (Build.VERSION.SDK_INT >= 33) {
            CardTitle(stringResource(R.string.app_language))
            // Each in its own language, so it can be found again after a wrong tap.
            Segments(listOf("Tiếng Việt", "English"), if (Lang.vietnamese) 0 else 1, Modifier.padding(vertical = 6.dp)) {
                Lang.choose(context, vietnamese = it == 0)
            }
            CardDivider()
        }

        CardTitle(stringResource(R.string.app_theme))
        Segments(
            listOf(R.string.app_theme_system, R.string.app_theme_light, R.string.app_theme_dark).map { stringResource(it) },
            settings.theme,
            Modifier.padding(top = 6.dp),
        ) { AppSettings.edit { copy(theme = it) } }
    }
}

@Composable
private fun AboutAndOtaCard() {
    val context = LocalContext.current
    val activity = context as? Activity
    val info = remember { context.packageManager.getPackageInfo(context.packageName, 0) }
    val otaState by OtaUpdater.state.collectAsState()

    SectionCard {
        CardTitle(stringResource(R.string.about_notes_title)) {
            StatusPill(stringResource(R.string.about_version, info.versionName.orEmpty()), ok = null)
        }
        when (val st = otaState) {
            is OtaUpdater.UiState.Checking -> HintText(stringResource(R.string.ota_checking))
            is OtaUpdater.UiState.UpToDate -> HintText(stringResource(R.string.ota_up_to_date, st.currentVersion))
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
            GlassButton(
                enabled = otaState !is OtaUpdater.UiState.Checking && otaState !is OtaUpdater.UiState.Downloading,
                onClick = { OtaUpdater.checkManual(context) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.ota_check))
            }
        }
        Spacer(Modifier.height(8.dp))
        HintText(stringResource(R.string.about_note_native))
        HintText(stringResource(R.string.about_note_privacy))
    }
}
