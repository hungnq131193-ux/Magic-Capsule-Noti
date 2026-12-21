package com.horigin.app.ui.onboarding

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.horigin.app.R
import com.horigin.app.capsule.HonorCapsule
import com.horigin.app.capsule.LiveUpdate
import com.horigin.app.core.PermissionChecker
import com.horigin.app.oem.OemIntents
import com.horigin.app.ui.common.SectionCard

@SuppressLint("BatteryLife") // Background exemption keeps NotificationListenerService alive on MagicOS.
@Composable
fun PermissionWizard(resumeTick: Int) {
    val context = LocalContext.current
    var localTick by remember { mutableIntStateOf(0) }
    val key = resumeTick + localTick
    val pkgUri = Uri.fromParts("package", context.packageName, null)

    val notifAccess = remember(key) { PermissionChecker.hasNotificationAccess(context) }
    val post = remember(key) { PermissionChecker.canPostNotifications(context) }
    val overlay = remember(key) { PermissionChecker.canDrawOverlays(context) }
    val battery = remember(key) { PermissionChecker.ignoresBatteryOptimizations(context) }
    val honorApi = remember { HonorCapsule.available() }
    val liveAllowed = remember(key) { LiveUpdate.canPost(context) }
    val postLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { localTick++ }

    Text(
        stringResource(R.string.perm_intro),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    Step(
        title = R.string.perm_notif,
        description = R.string.perm_notif_desc,
        granted = notifAccess,
        extra = {
            Text(
                stringResource(R.string.perm_notif_restricted),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(4.dp))
            OutlinedButton(onClick = { OemIntents.openAppDetails(context) }) {
                Text(stringResource(R.string.perm_open_app_info))
            }
        },
    ) {
        OemIntents.startOrDetails(context, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }

    Step(R.string.perm_post, R.string.perm_post_desc, post) {
        if (Build.VERSION.SDK_INT >= 33 && !post) {
            postLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            OemIntents.openAppDetails(context)
        }
    }

    Step(R.string.perm_overlay, R.string.perm_overlay_desc, overlay) {
        OemIntents.startOrDetails(context, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkgUri))
    }

    Step(
        title = R.string.perm_system_capsule,
        description = R.string.perm_system_capsule_desc,
        granted = liveAllowed ?: if (honorApi) null else false,
        extra = if (LiveUpdate.supported()) {
            {
                OutlinedButton(onClick = { LiveUpdate.openSettings(context) }) {
                    Text(stringResource(R.string.capsule_live_settings))
                }
            }
        } else {
            null
        },
    ) {
        OemIntents.openSystemNotificationSettings(context)
    }

    Step(R.string.perm_battery, R.string.perm_battery_desc, battery) {
        OemIntents.startOrDetails(context, Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri))
    }

    Step(R.string.perm_autostart, R.string.perm_autostart_desc, granted = null) {
        OemIntents.openAutoStart(context)
    }

    SectionCard {
        Text(stringResource(R.string.perm_lock_title), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(8.dp))
        LockIllustration()
        Spacer(Modifier.height(8.dp))
        Text(stringResource(R.string.perm_lock_desc), style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Step(
    title: Int,
    description: Int,
    granted: Boolean?,
    extra: (@Composable () -> Unit)? = null,
    onOpen: (() -> Unit)?,
) {
    SectionCard {
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(description),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (extra != null) {
            Spacer(Modifier.height(6.dp))
            extra()
        }
        Spacer(Modifier.height(6.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(
                    when (granted) {
                        true -> R.string.perm_granted
                        false -> R.string.perm_missing
                        null -> R.string.perm_unknown
                    },
                ),
                style = MaterialTheme.typography.labelLarge,
            )
            if (onOpen != null) {
                FilledTonalButton(onClick = onOpen) { Text(stringResource(R.string.perm_open)) }
            }
        }
    }
}

/** Simple recents card illustration with a drawn padlock badge. */
@Composable
private fun LockIllustration() {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        Box(
            Modifier
                .size(120.dp, 148.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Column(Modifier.padding(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(34.dp, 12.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(MaterialTheme.colorScheme.onSurface),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.labelSmall)
                }
            }
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .size(26.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(MaterialTheme.colorScheme.primary),
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier
                            .size(8.dp, 5.dp)
                            .border(1.6.dp, MaterialTheme.colorScheme.onPrimary, RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)),
                    )
                    Box(
                        Modifier
                            .size(10.dp, 7.dp)
                            .clip(RoundedCornerShape(2.dp))
                            .background(MaterialTheme.colorScheme.onPrimary),
                    )
                }
            }
            Text(
                text = "LOCKED",
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp),
            )
        }
    }
}
