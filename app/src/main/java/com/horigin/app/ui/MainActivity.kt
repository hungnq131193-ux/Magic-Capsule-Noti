package com.horigin.app.ui

import android.app.Activity
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.lifecycleScope
import com.horigin.app.R
import com.horigin.app.capsule.CapsuleMirror
import com.horigin.app.core.AppSettings
import com.horigin.app.core.DebugLog
import com.horigin.app.core.OtaUpdater
import com.horigin.app.core.PermissionChecker
import com.horigin.app.overlay.DropCard
import com.horigin.app.sources.NotifListener
import com.horigin.app.tiles.MasterTile
import com.horigin.app.ui.banner.BannerScreen
import com.horigin.app.ui.common.AppBackdrop
import com.horigin.app.ui.common.LocalDarkUi
import com.horigin.app.ui.common.appColors
import com.horigin.app.ui.common.panel
import com.horigin.app.ui.home.HomeScreen
import com.horigin.app.ui.onboarding.PermissionWizard
import com.horigin.app.ui.settings.SettingsScreen
import java.util.Locale
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    /** Bumped on every onResume so permission states are re-read when the user comes back. */
    private val resumeTick = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        AppSettings.init(applicationContext)
        setContent {
            val settings by AppSettings.state.collectAsState()
            val dark = when (settings.theme) {
                1 -> false
                2 -> true
                else -> isSystemInDarkTheme()
            }
            CompositionLocalProvider(LocalDarkUi provides dark) {
                MaterialTheme(colorScheme = appColors(dark)) {
                    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                        AppContent(this@MainActivity, resumeTick.intValue)
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumeTick.intValue++
        DebugLog.log("App", "Magic Capsule Noti opened")
        OtaUpdater.onActivityResumed(this)
        OtaUpdater.checkAuto(this)
        val ctx = this
        lifecycleScope.launch {
            val s = AppSettings.awaitLoaded()
            if (s.capsuleEnabled && PermissionChecker.hasNotificationAccess(ctx)) {
                NotifListener.ensureBound(ctx)
            }
            CapsuleMirror.onLookChanged(ctx)
            MasterTile.requestUpdate(ctx)
        }
    }

    override fun onPause() {
        DebugLog.log("App", "Magic Capsule Noti left")
        super.onPause()
    }
}

private data class TabInfo(val title: Int, val icon: Int)

private val tabs = listOf(
    TabInfo(R.string.tab_home, R.drawable.ic_tab_home),
    TabInfo(R.string.tab_banner, R.drawable.ic_tab_banner),
    TabInfo(R.string.tab_extras, R.drawable.ic_tab_extras),
    TabInfo(R.string.tab_system, R.drawable.ic_tab_perms),
)

@Composable
private fun AppContent(activity: Activity, resumeTick: Int) {
    val context = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val settings by AppSettings.state.collectAsState()
    val listenerConnected by NotifListener.connected.collectAsState()
    val otaState by OtaUpdater.state.collectAsState()
    val notifAccess = remember(resumeTick, listenerConnected) { PermissionChecker.hasNotificationAccess(context) }
    val postGranted = remember(resumeTick) { PermissionChecker.canPostNotifications(context) }
    val active = settings.capsuleEnabled && notifAccess && postGranted && listenerConnected

    // Keeps the drop-card warm pixel & wallpaper listener ready regardless of which tab is open.
    LaunchedEffect(resumeTick, settings.capsuleEnabled, settings.dropEnabled) {
        DropCard.standBy(context.applicationContext, settings.capsuleEnabled && settings.dropEnabled)
    }

    val safeTab = tab.coerceIn(0, tabs.lastIndex)

    AppBackdrop {
        Column(Modifier.fillMaxSize()) {
            Header(tabs[safeTab].title, active)
            Crossfade(safeTab, Modifier.weight(1f), animationSpec = tween(200), label = "tab") { current ->
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 110.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    when (current) {
                        0 -> HomeScreen(settings, listenerConnected, resumeTick, openPermissions = { tab = 3 })
                        1 -> BannerScreen(settings, resumeTick)
                        2 -> SettingsScreen(settings)
                        else -> PermissionWizard(settings, listenerConnected, resumeTick)
                    }
                }
            }
        }
        BottomBar(safeTab, Modifier.align(Alignment.BottomCenter)) { tab = it }
    }

    OtaDialogs(activity, otaState)
}

@Composable
private fun OtaDialogs(activity: Activity, state: OtaUpdater.UiState) {
    when (state) {
        is OtaUpdater.UiState.Available -> if (state.showDialog) {
            val verLabel = state.info.version
            AlertDialog(
                onDismissRequest = OtaUpdater::dismissDialog,
                title = { Text(stringResource(R.string.ota_dialog_title, verLabel)) },
                text = {
                    if (state.info.notes.isNotBlank()) {
                        Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
                            Text(state.info.notes, style = MaterialTheme.typography.bodyMedium)
                        }
                    } else {
                        Text(stringResource(R.string.ota_available_badge, verLabel))
                    }
                },
                confirmButton = {
                    Button(onClick = { OtaUpdater.startUpdate(activity, state.info) }) {
                        Text(stringResource(R.string.ota_update_now))
                    }
                },
                dismissButton = {
                    TextButton(onClick = OtaUpdater::dismissDialog) {
                        Text(stringResource(R.string.ota_later))
                    }
                },
            )
        }
        is OtaUpdater.UiState.Downloading -> {
            AlertDialog(
                onDismissRequest = {},
                title = { Text(stringResource(R.string.ota_downloading_title, state.info.version)) },
                text = {
                    Column(Modifier.fillMaxWidth()) {
                        if (state.totalBytes > 0L) {
                            LinearProgressIndicator(
                                progress = { (state.percent / 100f).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth(),
                            )
                            Spacer(Modifier.height(10.dp))
                            Text(
                                stringResource(
                                    R.string.ota_downloading_progress,
                                    formatMb(state.downloadedBytes),
                                    formatMb(state.totalBytes),
                                    state.percent,
                                ),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = OtaUpdater::cancelDownload) {
                        Text(stringResource(R.string.ota_cancel))
                    }
                },
            )
        }
        is OtaUpdater.UiState.NeedsInstallPermission -> {
            AlertDialog(
                onDismissRequest = OtaUpdater::dismissDialog,
                title = { Text(stringResource(R.string.ota_perm_title)) },
                text = { Text(stringResource(R.string.ota_perm_desc)) },
                confirmButton = {
                    Button(onClick = { OtaUpdater.openInstallPermissionSettings(activity) }) {
                        Text(stringResource(R.string.ota_perm_open))
                    }
                },
                dismissButton = {
                    TextButton(onClick = OtaUpdater::dismissDialog) {
                        Text(stringResource(R.string.ota_cancel))
                    }
                },
            )
        }
        else -> Unit
    }
}

private fun formatMb(bytes: Long): String = "%.1f MB".format(Locale.US, bytes.coerceAtLeast(0L) / (1024.0 * 1024.0))

@Composable
private fun Header(title: Int, on: Boolean) {
    Row(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 20.dp, end = 16.dp, top = 10.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.app_name),
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                stringResource(title),
                fontSize = 25.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Row(
            Modifier.panel(RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(if (on) Color(0xFF34C759) else MaterialTheme.colorScheme.onSurfaceVariant),
            )
            Spacer(Modifier.width(6.dp))
            Text(
                stringResource(if (on) R.string.home_running else R.string.home_stopped),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

/** Floating frosted bottom navigation bar with 4 balanced sections. */
@Composable
private fun BottomBar(selected: Int, modifier: Modifier, onSelect: (Int) -> Unit) {
    Row(
        modifier
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .fillMaxWidth()
            .shadow(18.dp, RoundedCornerShape(28.dp))
            .panel(RoundedCornerShape(28.dp))
            .padding(5.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        tabs.forEachIndexed { index, t ->
            val active = index == selected
            val tint by animateColorAsState(
                if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                label = "tabTint",
            )
            val bg by animateColorAsState(
                if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.15f) else Color.Transparent,
                label = "tabBg",
            )
            Column(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(22.dp))
                    .background(bg)
                    .clickable { onSelect(index) }
                    .padding(vertical = 7.dp, horizontal = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(painterResource(t.icon), contentDescription = null, tint = tint, modifier = Modifier.size(21.dp))
                Text(
                    stringResource(t.title),
                    fontSize = 11.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = tint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
