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
import androidx.compose.ui.unit.dp
import com.horigin.app.R
import com.horigin.app.core.PermissionChecker
import com.horigin.app.oem.NativeIsland
import com.horigin.app.oem.OemIntents
import com.horigin.app.sources.ForegroundApp
import com.horigin.app.sources.NoiseSource
import com.horigin.app.overlay.ui.Glyph
import com.horigin.app.overlay.ui.GlyphIcon
import com.horigin.app.ui.common.SectionCard

@SuppressLint("BatteryLife") // Asking for the exemption is the whole point: the overlay must survive in the background.
@Composable
fun PermissionWizard(resumeTick: Int) {
    val context = LocalContext.current
    var localTick by remember { mutableIntStateOf(0) }
    val key = resumeTick + localTick
    val pkgUri = Uri.fromParts("package", context.packageName, null)

    val overlay = remember(key) { PermissionChecker.canOverlay(context) }
    val notifAccess = remember(key) { PermissionChecker.hasNotificationAccess(context) }
    val battery = remember(key) { PermissionChecker.ignoresBatteryOptimizations(context) }
    val post = remember(key) { PermissionChecker.canPostNotifications(context) }
    val postLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { localTick++ }

    Text(
        stringResource(R.string.perm_intro),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    NativeIslandCard()

    Step(R.string.perm_overlay, R.string.perm_overlay_desc, overlay) {
        OemIntents.startOrDetails(context, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkgUri))
    }

    Step(
        R.string.perm_notif,
        R.string.perm_notif_desc,
        notifAccess,
        extra = {
            Text(
                stringResource(R.string.perm_notif_restricted),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            OutlinedButton(onClick = { OemIntents.openAppDetails(context) }) {
                Text(stringResource(R.string.perm_open_app_info))
            }
        },
    ) {
        OemIntents.startOrDetails(context, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
    }

    Step(R.string.perm_battery, R.string.perm_battery_desc, battery) {
        OemIntents.startOrDetails(context, Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri))
    }

    Step(R.string.perm_autostart, R.string.perm_autostart_desc, granted = null) {
        OemIntents.openAutoStart(context)
    }

    val usage = remember(key) { ForegroundApp.hasAccess(context) }
    Step(R.string.perm_usage, R.string.perm_usage_desc, usage) {
        OemIntents.startOrDetails(context, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
    }

    Step(R.string.perm_post, R.string.perm_post_desc, post) {
        if (Build.VERSION.SDK_INT >= 33 && !post) {
            postLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            OemIntents.openAppDetails(context)
        }
    }

    Step(R.string.perm_mic, R.string.perm_mic_desc, granted = remember(key) { NoiseSource.hasPermission(context) }, onOpen = null)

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

/** Simple drawn picture of a recents card with a lock badge (no branded screenshots). */
@Composable
private fun LockIllustration() {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
        Box(
            Modifier
                .size(120.dp, 150.dp)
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
                GlyphIcon(Glyph.LOCK, Modifier.size(16.dp), MaterialTheme.colorScheme.onPrimary)
            }
        }
    }
}

/** Detected phone + how to switch off the maker's own island so only H Origin shows. */
@Composable
private fun NativeIslandCard() {
    val context = LocalContext.current
    val info = remember { NativeIsland.detect() }
    SectionCard {
        Text(stringResource(R.string.native_title), style = MaterialTheme.typography.titleMedium)
        Text(
            stringResource(R.string.native_device, Build.MANUFACTURER + " " + Build.MODEL),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
        )
        if (info == null) {
            Text(stringResource(R.string.native_none), style = MaterialTheme.typography.bodySmall)
            return@SectionCard
        }
        Spacer(Modifier.height(4.dp))
        Text(
            stringResource(R.string.native_feature, info.brand, stringResource(info.feature)),
            style = MaterialTheme.typography.bodyMedium,
        )
        Spacer(Modifier.height(4.dp))
        Text(stringResource(info.steps), style = MaterialTheme.typography.bodySmall)
        Text(
            stringResource(if (info.verified) R.string.native_verified else R.string.native_unverified),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(6.dp))
        FilledTonalButton(onClick = { NativeIsland.openSettings(context) }) {
            Text(stringResource(R.string.native_open))
        }
    }
}
