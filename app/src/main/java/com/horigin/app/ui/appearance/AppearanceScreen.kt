package com.horigin.app.ui.appearance

import android.content.Intent
import android.view.WindowManager
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.horigin.app.overlay.ScreenSampler
import com.horigin.app.ui.CaptureActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.horigin.app.R
import com.horigin.app.core.AppSettings
import com.horigin.app.core.SettingsData
import com.horigin.app.overlay.IslandGeometry
import com.horigin.app.overlay.ui.PreviewPill
import com.horigin.app.ui.common.SectionCard
import com.horigin.app.ui.common.SettingSlider
import com.horigin.app.ui.common.SettingSwitch
import kotlin.math.roundToInt

/** 0 means "no border". */
private val borders = listOf(
    0x00000000, 0xFFFFFFFF, 0xFF8E8E93, 0xFF0A84FF, 0xFF30D158, 0xFFFF9F0A, 0xFFFF375F, 0xFFBF5AF2,
).map { it.toInt() }

@Composable
fun AppearanceScreen(settings: SettingsData) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    // Effective size in dp, so the sliders start from the automatic (camera-based) values.
    val geo = IslandGeometry.compute(context.getSystemService(WindowManager::class.java), density, settings)
    val widthDp = (geo.wPx / density).roundToInt()
    val heightDp = (geo.hPx / density).roundToInt()
    val cornerDp = (geo.cornerPx / density).roundToInt()

    SectionCard {
        Text(stringResource(R.string.app_preview), style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(8.dp))
        // Checkerboard-free neutral backdrop so both dark and light pills stay visible.
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .padding(vertical = 18.dp),
            contentAlignment = Alignment.Center,
        ) {
            PreviewPill(settings, widthDp.dp, heightDp.dp, cornerDp.dp)
        }
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(R.string.app_hint),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }

    SectionCard {
        Text(stringResource(R.string.app_section_style), style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(6.dp))
        Text(stringResource(R.string.app_bg_color), style = MaterialTheme.typography.bodyMedium)
        // The capsule is solid black or transparent; whatever is opened is always frosted glass.
        Chips(
            listOf(R.string.app_bg_black, R.string.app_bg_transparent),
            if ((settings.bgColor ushr 24) == 0) 1 else 0,
        ) { AppSettings.edit { copy(bgColor = if (it == 1) 0 else 0xFF000000.toInt()) } }
        Text(
            stringResource(R.string.app_glass_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if ((settings.bgColor ushr 24) == 0) {
            var warn by remember { mutableStateOf(false) }
            val measuring by ScreenSampler.light.collectAsState()
            SettingSwitch(
                stringResource(R.string.exact_title),
                stringResource(
                    if (settings.exactColor && measuring == null) R.string.exact_desc_paused else R.string.exact_desc,
                ),
                settings.exactColor,
            ) { on ->
                if (on) warn = true else AppSettings.edit { copy(exactColor = false) }
            }
            if (settings.exactColor && measuring == null) {
                TextButton(onClick = {
                    context.startActivity(Intent(context, CaptureActivity::class.java))
                }) { Text(stringResource(R.string.exact_resume)) }
            }
            if (warn) {
                AlertDialog(
                    onDismissRequest = { warn = false },
                    title = { Text(stringResource(R.string.exact_title)) },
                    text = { Text(stringResource(R.string.exact_warn)) },
                    confirmButton = {
                        TextButton(onClick = {
                            warn = false
                            context.startActivity(Intent(context, CaptureActivity::class.java))
                        }) { Text(stringResource(R.string.exact_ok)) }
                    },
                    dismissButton = {
                        TextButton(onClick = { warn = false }) { Text(stringResource(R.string.cancel)) }
                    },
                )
            }
        }
        Text(stringResource(R.string.app_border_color), style = MaterialTheme.typography.bodyMedium)
        Swatches(borders, settings.borderColor) { AppSettings.edit { copy(borderColor = it) } }
        SettingSlider(stringResource(R.string.app_opacity, settings.opacity), settings.opacity, 30..100) {
            AppSettings.edit { copy(opacity = it) }
        }
        Text(stringResource(R.string.app_anim), style = MaterialTheme.typography.bodyMedium)
        Chips(
            listOf(R.string.app_anim_slow, R.string.app_anim_medium, R.string.app_anim_fast),
            settings.animSpeed,
        ) { AppSettings.edit { copy(animSpeed = it) } }
        Text(stringResource(R.string.app_theme), style = MaterialTheme.typography.bodyMedium)
        Chips(
            listOf(R.string.app_theme_system, R.string.app_theme_light, R.string.app_theme_dark),
            settings.theme,
        ) { AppSettings.edit { copy(theme = it) } }
    }

    SectionCard {
        Text(stringResource(R.string.app_section_position), style = MaterialTheme.typography.labelLarge)
        SettingSwitch(
            stringResource(R.string.app_below_sb),
            stringResource(R.string.app_below_sb_desc),
            settings.belowStatusBar,
        ) { AppSettings.edit { copy(belowStatusBar = it) } }
        HorizontalDivider()
        SettingSwitch(
            stringResource(R.string.app_handle),
            stringResource(R.string.app_handle_desc),
            settings.extendPill,
        ) { AppSettings.edit { copy(extendPill = it) } }
        HorizontalDivider()
        SettingSlider(label(R.string.app_offset_x, settings.offsetXDp), settings.offsetXDp, -160..160) {
            AppSettings.edit { copy(offsetXDp = it) }
        }
        SettingSlider(label(R.string.app_offset_y, settings.offsetYDp), settings.offsetYDp, -30..120) {
            AppSettings.edit { copy(offsetYDp = it) }
        }
        SettingSlider(label(R.string.app_width, widthDp), widthDp, 40..260) {
            AppSettings.edit { copy(widthDp = it) }
        }
        SettingSlider(label(R.string.app_height, heightDp), heightDp, 16..60) {
            AppSettings.edit { copy(heightDp = it) }
        }
        SettingSlider(label(R.string.app_corner, cornerDp), cornerDp, 0..30) {
            AppSettings.edit { copy(cornerDp = it) }
        }
        Button(onClick = {
            AppSettings.edit { copy(offsetXDp = 0, offsetYDp = 0, widthDp = 0, heightDp = 0, cornerDp = -1) }
        }) { Text(stringResource(R.string.app_recenter)) }
    }
}

@Composable
private fun Swatches(colors: List<Int>, selected: Int, onPick: (Int) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        for (color in colors) {
            val isSelected = color == selected
            Box(
                Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(if (color == 0) MaterialTheme.colorScheme.surface else Color(color))
                    .border(
                        if (isSelected) 3.dp else 1.dp,
                        if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        CircleShape,
                    )
                    .clickable { onPick(color) },
                contentAlignment = Alignment.Center,
            ) {
                // The "no border" swatch is marked with a dash.
                if (color == 0) Text("–", color = MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

@Composable
private fun Chips(labels: List<Int>, selected: Int, onPick: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        labels.forEachIndexed { index, label ->
            FilterChip(selected = selected == index, onClick = { onPick(index) }, label = { Text(stringResource(label)) })
        }
    }
}

@Composable
private fun label(title: Int, value: Int): String =
    stringResource(title) + ": " + stringResource(R.string.app_value_dp, value)
