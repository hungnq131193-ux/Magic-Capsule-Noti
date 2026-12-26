package com.horigin.app.ui.banner

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.horigin.app.R
import com.horigin.app.capsule.AppIdentity
import com.horigin.app.capsule.CapsulePolicy
import com.horigin.app.capsule.CardPresenter
import com.horigin.app.core.AppSettings
import com.horigin.app.core.SettingsData
import com.horigin.app.ui.common.CardDivider
import com.horigin.app.ui.common.CardTitle
import com.horigin.app.ui.common.HintText

/** Apps whose own banner still covers the glass card, each with the way to the switch that really turns it off. */
@Composable
internal fun BannerOverlaps(settings: SettingsData) {
    val context = LocalContext.current
    val banners by CardPresenter.bannerOverCard.collectAsState()
    val pending = remember(banners, settings.dropBannerDone) { banners.filter { it !in settings.dropBannerDone } }
    if (pending.isEmpty()) return

    CardDivider()
    CardTitle(stringResource(R.string.drop_banner_overlap_title, pending.size))
    HintText(stringResource(R.string.drop_banner_hint))
    for (key in pending) {
        val pkg = key.substringBefore('|')
        val channel = key.substringAfter('|')
        val inApp = CapsulePolicy.isInAppChannel(channel)
        val name = remember(pkg) { AppIdentity.resolveAppLabel(context, pkg).ifEmpty { pkg } }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(
                onClick = { if (!inApp || !context.tryStart(inAppSettings(pkg))) context.openChannel(pkg, channel) },
                modifier = Modifier.weight(1f),
            ) { Text(stringResource(if (inApp) R.string.drop_banner_open_app else R.string.drop_banner_open, name)) }
            TextButton(onClick = { AppSettings.edit { copy(dropBannerDone = dropBannerDone + key) } }) {
                Text(stringResource(R.string.drop_banner_done))
            }
        }
        if (inApp) HintText(stringResource(R.string.drop_banner_in_app, name))
    }
}

/** Settings page of Telegram and its forks; there is no link to the notification page itself. */
private fun inAppSettings(pkg: String) = Intent(Intent.ACTION_VIEW, Uri.parse("tg://settings")).setPackage(pkg)

private fun Context.openChannel(pkg: String, channel: String) {
    val ofApp = Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
    val ofChannel = Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
        .putExtra(Settings.EXTRA_APP_PACKAGE, pkg)
        .putExtra(Settings.EXTRA_CHANNEL_ID, channel)
    if (channel.isEmpty() || !tryStart(ofChannel)) tryStart(ofApp)
}

private fun Context.tryStart(intent: Intent): Boolean = try {
    startActivity(intent)
    true
} catch (_: RuntimeException) {
    false
}
