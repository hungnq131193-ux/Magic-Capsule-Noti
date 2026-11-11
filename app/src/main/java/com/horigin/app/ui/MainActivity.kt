package com.horigin.app.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.horigin.app.R
import com.horigin.app.core.AppSettings
import com.horigin.app.core.PermissionChecker
import com.horigin.app.overlay.OverlayService
import com.horigin.app.ui.about.AboutScreen
import com.horigin.app.ui.appearance.AppearanceScreen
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
            MaterialTheme(colorScheme = if (dark) darkColorScheme() else lightColorScheme()) {
                Surface(Modifier.fillMaxSize()) { AppContent(resumeTick.intValue) }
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppContent(resumeTick: Int) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val settings by AppSettings.state.collectAsState()
    val running by OverlayService.running.collectAsState()
    val titles = listOf(
        R.string.tab_home,
        R.string.tab_perms,
        R.string.tab_features,
        R.string.tab_appearance,
        R.string.tab_about,
    )
    Column(Modifier.fillMaxSize().safeDrawingPadding()) {
        PrimaryScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
            titles.forEachIndexed { index, title ->
                Tab(selected = tab == index, onClick = { tab = index }, text = { Text(stringResource(title)) })
            }
        }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (tab) {
                0 -> HomeScreen(settings, running, resumeTick, openPermissions = { tab = 1 })
                1 -> PermissionWizard(resumeTick)
                2 -> FeaturesScreen(settings, resumeTick, openPermissions = { tab = 1 })
                3 -> AppearanceScreen(settings)
                else -> AboutScreen()
            }
        }
    }
}
