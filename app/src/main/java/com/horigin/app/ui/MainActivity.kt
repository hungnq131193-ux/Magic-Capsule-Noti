package com.horigin.app.ui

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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.horigin.app.R
import com.horigin.app.core.AppSettings
import com.horigin.app.core.PermissionChecker
import com.horigin.app.overlay.OverlayService
import com.horigin.app.ui.about.AboutScreen
import com.horigin.app.ui.appearance.AppearanceScreen
import com.horigin.app.ui.common.AppBackdrop
import com.horigin.app.ui.common.LocalDarkUi
import com.horigin.app.ui.common.appColors
import com.horigin.app.ui.common.glass
import com.horigin.app.ui.features.FeaturesScreen
import com.horigin.app.ui.home.HomeScreen
import com.horigin.app.ui.onboarding.PermissionWizard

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
                        AppContent(resumeTick.intValue)
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumeTick.intValue++
        // Bring the island back if it should be on (e.g. the permission was just granted).
        if (AppSettings.state.value.masterEnabled && !OverlayService.running.value && PermissionChecker.canOverlay(this)) {
            OverlayService.start(this)
        }
        // The microphone foreground type can only be (re)acquired while the app is in front.
        OverlayService.refresh(this)
    }
}

private data class TabInfo(val title: Int, val icon: Int)

private val tabs = listOf(
    TabInfo(R.string.tab_home, R.drawable.ic_tab_home),
    TabInfo(R.string.tab_perms, R.drawable.ic_tab_perms),
    TabInfo(R.string.tab_features, R.drawable.ic_tab_features),
    TabInfo(R.string.tab_appearance, R.drawable.ic_tab_appearance),
    TabInfo(R.string.tab_about, R.drawable.ic_tab_about),
)

@Composable
private fun AppContent(resumeTick: Int) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val settings by AppSettings.state.collectAsState()
    val running by OverlayService.running.collectAsState()
    AppBackdrop {
        Column(Modifier.fillMaxSize()) {
            Header(tabs[tab].title, running && settings.masterEnabled)
            Crossfade(tab, Modifier.weight(1f), animationSpec = tween(220), label = "tab") { current ->
                Column(
                    Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 112.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    when (current) {
                        0 -> HomeScreen(settings, running, resumeTick, openPermissions = { tab = 1 })
                        1 -> PermissionWizard(resumeTick)
                        2 -> FeaturesScreen(settings, resumeTick, openPermissions = { tab = 1 })
                        3 -> AppearanceScreen(settings)
                        else -> AboutScreen()
                    }
                }
            }
        }
        BottomBar(tab, Modifier.align(Alignment.BottomCenter)) { tab = it }
    }
}

@Composable
private fun Header(title: Int, on: Boolean) {
    Row(
        Modifier
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(start = 20.dp, end = 16.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                stringResource(R.string.app_name),
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                stringResource(title),
                fontSize = 26.sp,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        // Status chip: a small glass capsule with a green or grey dot.
        Row(
            Modifier.glass(RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 7.dp),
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
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

/** Floating frosted bar at the bottom with the five sections. */
@Composable
private fun BottomBar(selected: Int, modifier: Modifier, onSelect: (Int) -> Unit) {
    Row(
        modifier
            .navigationBarsPadding()
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .fillMaxWidth()
            .glass(RoundedCornerShape(30.dp), strong = true)
            .padding(6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        tabs.forEachIndexed { index, t ->
            val active = index == selected
            val tint by animateColorAsState(
                if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                label = "tabTint",
            )
            val bg by animateColorAsState(
                if (active) MaterialTheme.colorScheme.primary.copy(alpha = 0.16f) else Color.Transparent,
                label = "tabBg",
            )
            Column(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(24.dp))
                    .background(bg)
                    .clickable { onSelect(index) }
                    .padding(vertical = 7.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(painterResource(t.icon), contentDescription = null, tint = tint, modifier = Modifier.size(22.dp))
                Text(
                    stringResource(t.title),
                    fontSize = 11.sp,
                    fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    color = tint,
                    maxLines = 1,
                )
            }
        }
    }
}
