package com.horigin.app.ui

import android.app.Activity
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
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
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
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
import com.horigin.app.sources.LocationSource
import com.horigin.app.sources.NotifListener
import com.horigin.app.tiles.MasterTile
import com.horigin.app.ui.banner.BannerScreen
import com.horigin.app.ui.common.AppBackdrop
import com.horigin.app.ui.common.Drip
import com.horigin.app.ui.common.Glass
import com.horigin.app.ui.common.GlassPane
import com.horigin.app.ui.common.LocalBackdrop
import com.horigin.app.ui.common.LocalDarkUi
import com.horigin.app.ui.common.appColors
import com.horigin.app.ui.common.glass
import com.horigin.app.ui.common.glassHost
import com.horigin.app.ui.common.pull
import com.horigin.app.ui.grip.GripScreen
import com.horigin.app.ui.home.HomeScreen
import com.horigin.app.ui.onboarding.PermissionWizard
import com.horigin.app.ui.settings.SettingsScreen
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    /** Bumped on every onResume so permission states are re-read when the user comes back. */
    private val resumeTick = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val settings by AppSettings.state.collectAsState()
            val dark = when (settings.theme) {
                1 -> false
                2 -> true
                else -> isSystemInDarkTheme()
            }
            // The theme chosen here may differ from the phone's, and then its bar icons could not be seen.
            LaunchedEffect(dark) {
                val style = if (dark) {
                    SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
                }
                enableEdgeToEdge(style, style)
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
        DebugLog.log("App") { "Magic Capsule Noti opened" }
        OtaUpdater.onActivityResumed(this)
        OtaUpdater.checkAuto(this)
        val ctx = this
        lifecycleScope.launch {
            val s = AppSettings.awaitLoaded()
            if (s.needsListener) NotifListener.ensureBound(ctx)
            CapsuleMirror.onLookChanged(ctx)
            // Without "always allow" the position can only be read while the app is open: now.
            if (s.weatherEnabled && s.weatherAuto) LocationSource.update(ctx, retry = true)
            MasterTile.requestUpdate(ctx)
        }
    }

    override fun onPause() {
        DebugLog.log("App") { "Magic Capsule Noti left" }
        super.onPause()
    }
}

private data class TabInfo(val title: Int, val icon: Int)

private val tabs = listOf(
    TabInfo(R.string.tab_home, R.drawable.ic_tab_home),
    TabInfo(R.string.tab_banner, R.drawable.ic_tab_banner),
    TabInfo(R.string.tab_grip, R.drawable.ic_tab_grip),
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
    val active = notifAccess && listenerConnected && (settings.capsuleEnabled && postGranted || settings.gripEnabled)

    // Again on every return: the permission may just have been given.
    LaunchedEffect(resumeTick, settings.needsStandBy) {
        DropCard.standBy(context.applicationContext, settings.needsStandBy)
    }

    val safeTab = tab.coerceIn(0, tabs.lastIndex)

    // Measured: it grows with the font size and with a navigation bar of three buttons.
    var barHeight by remember { mutableStateOf(98.dp) }
    val density = LocalDensity.current

    AppBackdrop {
        Column(Modifier.fillMaxSize()) {
            Header(tabs[safeTab].title, active)
            Crossfade(safeTab, Modifier.weight(1f), animationSpec = tween(200), label = "tab") { current ->
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = barHeight + 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    when (current) {
                        0 -> HomeScreen(settings, listenerConnected, resumeTick, openPermissions = { tab = tabs.lastIndex })
                        1 -> BannerScreen(settings, resumeTick)
                        2 -> GripScreen(settings, notifAccess, resumeTick)
                        3 -> SettingsScreen(settings)
                        else -> PermissionWizard(settings, listenerConnected, resumeTick)
                    }
                }
            }
        }
        BottomBar(
            safeTab,
            Modifier.align(Alignment.BottomCenter).onSizeChanged { barHeight = with(density) { it.height.toDp() } },
        ) { tab = it }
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
            Modifier.glass(Glass.card(LocalDarkUi.current), 99.dp).padding(horizontal = 13.dp, vertical = 7.dp),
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

/** Floating glass bar; a clear drop glides to the current tab, is pulled long on the way and can be dragged. */
@Composable
private fun BottomBar(selected: Int, modifier: Modifier, onSelect: (Int) -> Unit) {
    val dark = LocalDarkUi.current
    val art = LocalBackdrop.current
    val scope = rememberCoroutineScope()
    val bar = remember { GlassPane() }
    val drop = remember { GlassPane() }
    val at = remember { Animatable(selected.toFloat()) }
    val current by rememberUpdatedState(selected)
    val choose by rememberUpdatedState(onSelect)
    val side = 5.dp
    LaunchedEffect(selected) { at.animateTo(selected.toFloat(), tween(440, easing = Drip)) }
    Row(
        modifier
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 10.dp)
            .fillMaxWidth()
            .glassHost(bar)
            .onGloballyPositioned { drop.at = it.positionInWindow() }
            .drawBehind {
                bar.draw(this, art, dark, Glass.bar(dark), 99.dp)
                val cell = (size.width - 2 * side.toPx()) / tabs.size
                val pull = pull(at.value)
                val wide = cell * (1 + 0.22f * pull)
                val high = (size.height - 2 * side.toPx()) * (1 - 0.08f * pull)
                val middle = side.toPx() + cell * (at.value.coerceIn(-0.05f, tabs.size - 0.95f) + 0.5f)
                drop.draw(
                    this, art, dark, Glass.drop(dark), 99.dp,
                    Offset((middle - wide / 2).coerceIn(2f, size.width - wide - 2f), (size.height - high) / 2), Size(wide, high),
                )
            }
            .pointerInput(Unit) {
                val cell = (size.width - 2 * side.toPx()) / tabs.size
                val settle = { target: Int ->
                    if (target != current) choose(target) else scope.launch { at.animateTo(target.toFloat(), tween(440, easing = Drip)) }
                }
                detectHorizontalDragGestures(
                    onDragEnd = { settle(at.value.roundToInt().coerceIn(0, tabs.lastIndex)) },
                    onDragCancel = { settle(current) },
                ) { change, _ ->
                    change.consume()
                    val to = ((change.position.x - side.toPx()) / cell - 0.5f).coerceIn(0f, tabs.lastIndex.toFloat())
                    scope.launch { at.snapTo(to) }
                }
            }
            .padding(side),
    ) {
        tabs.forEachIndexed { index, t ->
            val active = index == selected
            val tint by animateColorAsState(
                if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                label = "tabTint",
            )
            Column(
                Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .selectable(active, role = Role.Tab) { onSelect(index) }
                    .padding(vertical = 8.dp, horizontal = 2.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(painterResource(t.icon), contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
                Text(
                    stringResource(t.title),
                    fontSize = 11.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                    color = tint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
