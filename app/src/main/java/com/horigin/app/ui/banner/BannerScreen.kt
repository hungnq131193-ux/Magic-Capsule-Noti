package com.horigin.app.ui.banner

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.horigin.app.R
import com.horigin.app.capsule.CapsuleLook
import com.horigin.app.capsule.CapsuleMirror
import com.horigin.app.capsule.CardPresenter
import com.horigin.app.core.AppSettings
import com.horigin.app.core.SettingsData
import com.horigin.app.overlay.DropCard
import com.horigin.app.overlay.DropGeometry
import com.horigin.app.overlay.HonorGlass
import com.horigin.app.ui.common.AppPickerDialog
import com.horigin.app.ui.common.CardDivider
import com.horigin.app.ui.common.CardTitle
import com.horigin.app.ui.common.HintText
import com.horigin.app.ui.common.SectionCard
import com.horigin.app.ui.common.Segments
import com.horigin.app.ui.common.SettingSlider
import com.horigin.app.ui.common.SettingSwitch
import com.horigin.app.ui.common.WarningCard

private const val BANNER_TEST_DELAY_MS = 3_000L
private const val SPEED_TEST_DELAY_MS = 250L

@Composable
fun BannerScreen(settings: SettingsData, resumeTick: Int) {
    if (!DropCard.supported) {
        SectionCard {
            CardTitle(stringResource(R.string.drop_title))
            HintText(stringResource(R.string.drop_unsupported))
        }
        return
    }

    val context = LocalContext.current
    val appContext = context.applicationContext
    val allowed = remember(resumeTick) { DropCard.canDraw(context) }
    val failure by DropCard.failure.collectAsState()
    val log by CardPresenter.log.collectAsState()
    var picking by remember { mutableStateOf(false) }
    var showLog by rememberSaveable { mutableStateOf(false) }

    val askPermission = {
        val direct = Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.fromParts("package", context.packageName, null))
        if (!context.tryStart(direct)) context.tryStart(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
    }

    fun updateDropApps(all: Boolean, chosen: Set<String>, blocked: Set<String>) {
        AppSettings.edit {
            copy(dropAllApps = all, dropApps = chosen, dropBlockedApps = blocked)
        }
        CapsuleMirror.pruneDropApps(appContext, settings.dropEnabled, all, chosen, blocked)
    }

    // Live interactive visual preview of the liquid-glass card, rim thickness, and ink contrast.
    GlassBannerPreview(settings)

    if (settings.dropEnabled && !allowed) {
        WarningCard(stringResource(R.string.drop_need_overlay)) {
            Spacer(Modifier.height(6.dp))
            Button(onClick = { askPermission() }) { Text(stringResource(R.string.drop_grant)) }
        }
    }

    SectionCard {
        CardTitle(stringResource(R.string.drop_title))
        SettingSwitch(
            title = stringResource(R.string.drop_switch),
            description = stringResource(R.string.drop_switch_desc),
            checked = settings.dropEnabled,
        ) { on ->
            AppSettings.edit(onSaved = { CapsuleMirror.onLookChanged(appContext) }) { copy(dropEnabled = on) }
            if (on && !allowed) {
                askPermission()
            } else if (on && !settings.dropAllApps && settings.dropApps.isEmpty()) {
                picking = true
            }
        }
        AnimatedVisibility(visible = settings.dropEnabled) {
            Column {
                CardDivider()
                SettingSwitch(
                    title = stringResource(R.string.drop_hide_landscape),
                    description = stringResource(R.string.drop_hide_landscape_desc),
                    checked = settings.dropHideLandscape,
                ) { on ->
                    AppSettings.edit(onSaved = { CapsuleMirror.onLookChanged(appContext) }) {
                        copy(dropHideLandscape = on)
                    }
                }
                Spacer(Modifier.height(4.dp))
                SettingSwitch(
                    title = stringResource(R.string.drop_hide_camera),
                    description = stringResource(R.string.drop_hide_camera_desc),
                    checked = settings.dropHideCamera,
                ) { on ->
                    AppSettings.edit { copy(dropHideCamera = on) }
                }
            }
        }
        AnimatedVisibility(visible = settings.dropEnabled && allowed) {
            Column {
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilledTonalButton(
                        onClick = {
                            CapsuleMirror.sendTest(context, CapsuleLook.Style.MESSAGE, BANNER_TEST_DELAY_MS)
                            Toast.makeText(context, R.string.look_try_hint, Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.drop_try_msg), maxLines = 1) }
                    FilledTonalButton(
                        onClick = {
                            CapsuleMirror.sendTest(context, CapsuleLook.Style.CALL, BANNER_TEST_DELAY_MS)
                            Toast.makeText(context, R.string.look_try_hint, Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.drop_try_call), maxLines = 1) }
                }
            }
        }
        failure?.let {
            Spacer(Modifier.height(6.dp))
            HintText(stringResource(R.string.drop_error, it))
        }
        if (DropCard.blurred == false) {
            Spacer(Modifier.height(4.dp))
            HintText(stringResource(R.string.drop_no_blur))
        }
    }

    SpeedCard(settings, canPlay = settings.dropEnabled && allowed)

    SectionCard {
        CardTitle(stringResource(R.string.drop_style_card))
        Text(
            stringResource(R.string.drop_glass),
            Modifier.padding(top = 4.dp),
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Segments(
            listOf(R.string.drop_glass_clear, R.string.drop_glass_medium, R.string.drop_glass_milky).map { stringResource(it) },
            settings.dropGlass,
            Modifier.padding(vertical = 8.dp),
        ) {
            AppSettings.edit { copy(dropGlass = it) }
            DropCard.hide(animated = false)
        }
        if (settings.dropGlass == 0) {
            Segments(
                listOf(R.string.drop_liquid_dome, R.string.drop_liquid_waves, R.string.drop_liquid_rim).map { stringResource(it) },
                settings.dropLiquid,
                Modifier.padding(bottom = 8.dp),
            ) {
                AppSettings.edit { copy(dropLiquid = it) }
                DropCard.hide(animated = false)
            }
            HintText(stringResource(R.string.drop_glass_clear_hint))
            when (HonorGlass.state) {
                HonorGlass.OK -> HintText(stringResource(R.string.drop_lens_ok))
                HonorGlass.FAILED -> HintText(stringResource(R.string.drop_lens_failed, HonorGlass.failure))
            }
        }

        CardDivider()

        Text(
            stringResource(R.string.drop_ink_title),
            fontSize = 13.5.sp,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Segments(
            listOf(R.string.drop_ink_auto, R.string.drop_ink_light, R.string.drop_ink_dark).map { stringResource(it) },
            settings.dropInkMode,
            Modifier.padding(vertical = 8.dp),
        ) {
            AppSettings.edit(onSaved = { DropCard.refreshContrast() }) { copy(dropInkMode = it) }
        }
        HintText(stringResource(R.string.drop_ink_hint))
    }

    SectionCard {
        CardTitle(stringResource(R.string.drop_apps_card))
        Segments(
            listOf(stringResource(R.string.capsule_all_apps), stringResource(R.string.capsule_per_app_mode)),
            if (settings.dropAllApps) 0 else 1,
            Modifier.padding(vertical = 8.dp),
        ) {
            updateDropApps(it == 0, settings.dropApps, settings.dropBlockedApps)
            if (it == 1 && settings.dropApps.isEmpty()) picking = true
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            val none = !settings.dropAllApps && settings.dropApps.isEmpty()
            Text(
                when {
                    none -> stringResource(R.string.capsule_no_apps_warn)
                    !settings.dropAllApps -> stringResource(R.string.capsule_apps, settings.dropApps.size)
                    settings.dropBlockedApps.isEmpty() -> stringResource(R.string.capsule_apps_all_active)
                    else -> stringResource(R.string.capsule_apps_all_except, settings.dropBlockedApps.size)
                },
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = if (none) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.width(10.dp))
            FilledTonalButton(onClick = { picking = true }) { Text(stringResource(R.string.feat_choose)) }
        }

        BannerOverlaps(settings)

        if (log.isNotEmpty()) {
            CardDivider()
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { showLog = !showLog }
                    .padding(vertical = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.drop_log_toggle, log.size),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    if (showLog) "▲" else "▼",
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            AnimatedVisibility(visible = showLog) {
                Column(Modifier.padding(top = 4.dp)) {
                    log.forEach { HintText(it) }
                }
            }
        }
    }

    if (picking) {
        AppPickerDialog(
            title = stringResource(R.string.drop_apps_picker_title),
            allApps = settings.dropAllApps,
            selected = settings.dropApps,
            blocked = settings.dropBlockedApps,
            onUpdate = ::updateDropApps,
            onClose = { picking = false },
        )
    }
}

/** Fast to slow; letting go saves the pace and plays the real card once. */
@Composable
private fun SpeedCard(settings: SettingsData, canPlay: Boolean) {
    val appContext = LocalContext.current.applicationContext
    var speed by remember(settings.dropSpeedMs) { mutableIntStateOf(settings.dropSpeedMs) }

    fun apply(ms: Int) {
        speed = ms
        // A card that is still open would only swap its words instead of dripping in again.
        DropCard.hide(animated = false)
        AppSettings.edit(
            onSaved = { if (canPlay) CapsuleMirror.sendTest(appContext, CapsuleLook.Style.MESSAGE, SPEED_TEST_DELAY_MS) },
        ) { copy(dropSpeedMs = ms) }
    }

    SectionCard {
        CardTitle(stringResource(R.string.drop_speed_card))
        SettingSlider(
            title = stringResource(R.string.drop_speed),
            valueLabel = stringResource(R.string.drop_speed_val, speed / 1000f),
            value = speed,
            range = DropGeometry.FASTEST_MS..DropGeometry.SLOWEST_MS,
            onDone = { apply(speed) },
        ) { speed = DropGeometry.enterMs(it) }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            HintText(stringResource(R.string.drop_speed_fast))
            HintText(stringResource(R.string.drop_speed_slow))
        }
        HintText(stringResource(if (canPlay) R.string.drop_speed_hint else R.string.drop_speed_hint_off))
        if (speed != DropGeometry.ENTER_MS) {
            TextButton(onClick = { apply(DropGeometry.ENTER_MS) }) { Text(stringResource(R.string.drop_speed_reset)) }
        }
    }
}

internal fun Context.tryStart(intent: Intent): Boolean = try {
    startActivity(intent)
    true
} catch (_: RuntimeException) {
    false
}
