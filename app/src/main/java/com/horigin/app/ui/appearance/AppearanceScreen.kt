package com.horigin.app.ui.appearance

import android.view.WindowManager
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import com.horigin.app.R
import com.horigin.app.core.AppSettings
import com.horigin.app.core.SettingsData
import com.horigin.app.overlay.IslandGeometry
import com.horigin.app.ui.common.SectionCard
import com.horigin.app.ui.common.SettingSlider
import com.horigin.app.ui.common.SettingSwitch
import kotlin.math.roundToInt

@Composable
fun AppearanceScreen(settings: SettingsData) {
    val context = LocalContext.current
    val density = LocalDensity.current.density
    // Effective size in dp, so the sliders start from the automatic (camera-based) values.
    val geo = IslandGeometry.compute(context.getSystemService(WindowManager::class.java), density, settings)
    val widthDp = (geo.wPx / density).roundToInt()
    val heightDp = (geo.hPx / density).roundToInt()
    val cornerDp = (geo.cornerPx / density).roundToInt()

    Text(
        stringResource(R.string.app_hint),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

    SectionCard {
        SettingSwitch(
            stringResource(R.string.app_below_sb),
            stringResource(R.string.app_below_sb_desc),
            settings.belowStatusBar,
        ) { AppSettings.edit { copy(belowStatusBar = it) } }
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
private fun label(title: Int, value: Int): String =
    stringResource(title) + ": " + stringResource(R.string.app_value_dp, value)
