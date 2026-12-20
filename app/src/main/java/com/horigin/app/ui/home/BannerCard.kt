package com.horigin.app.ui.home

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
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
import com.horigin.app.core.AppSettings
import com.horigin.app.core.SettingsData
import com.horigin.app.oem.OemIntents
import com.horigin.app.sources.BannerGuard
import com.horigin.app.sources.NotifListener
import com.horigin.app.ui.common.SectionCard
import com.horigin.app.ui.common.SettingSwitch

private const val MAX_ROWS = 5

/** Turning off pop-up banners that only repeat what the capsule shows. */
@Composable
fun BannerCard(settings: SettingsData, resumeTick: Int) {
    val context = LocalContext.current
    val banners by BannerGuard.banners.collectAsState()
    var linkTick by remember { mutableStateOf(0) }
    val linked = remember(resumeTick, linkTick) { BannerGuard.isLinked(context) }
    val dialog = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        linkTick++
        if (BannerGuard.isLinked(context)) AppSettings.edit { copy(bannerAuto = true) }
    }
    val restore = {
        if (!NotifListener.restoreBanners()) {
            Toast.makeText(context, R.string.banner_restore_failed, Toast.LENGTH_LONG).show()
        }
    }

    SectionCard {
        Text(stringResource(R.string.banner_section), style = MaterialTheme.typography.labelLarge)
        Text(
            stringResource(R.string.banner_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        if (banners.isEmpty()) {
            Text(
                stringResource(R.string.banner_none),
                Modifier.padding(vertical = 8.dp),
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        for (banner in banners.takeLast(MAX_ROWS).asReversed()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(banner.app, style = MaterialTheme.typography.bodyMedium)
                    Text(
                        banner.channelName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
                TextButton(onClick = { OemIntents.openChannelSettings(context, banner.pkg, banner.channelId) }) {
                    Text(stringResource(R.string.banner_turn_off))
                }
            }
        }
        HorizontalDivider(Modifier.padding(vertical = 4.dp))
        SettingSwitch(
            title = stringResource(R.string.banner_auto),
            description = stringResource(if (linked) R.string.banner_auto_desc else R.string.banner_auto_need_link),
            checked = settings.bannerAuto && linked,
        ) { on ->
            when {
                !on -> {
                    AppSettings.edit { copy(bannerAuto = false) }
                    restore()
                }
                linked -> AppSettings.edit { copy(bannerAuto = true) }
                else -> BannerGuard.link(
                    context,
                    onDialog = { dialog.launch(IntentSenderRequest.Builder(it).build()) },
                    onFailed = { Toast.makeText(context, R.string.banner_link_failed, Toast.LENGTH_LONG).show() },
                )
            }
        }
        if (settings.loweredChannels.isNotEmpty()) {
            TextButton(onClick = {
                AppSettings.edit { copy(bannerAuto = false) }
                restore()
            }) {
                Text(stringResource(R.string.banner_restore, settings.loweredChannels.size))
            }
        }
    }
}
