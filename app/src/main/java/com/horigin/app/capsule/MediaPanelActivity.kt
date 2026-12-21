package com.horigin.app.capsule

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.horigin.app.core.AppSettings
import com.horigin.app.core.DebugLog
import com.horigin.app.overlay.GlassIsland
import com.horigin.app.ui.common.LiquidGlass
import com.horigin.app.ui.common.PlayerCard
import com.horigin.app.ui.common.appColors
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * The player that grows out of the capsule when it is tapped. Uses a see-through screen (no overlay
 * permission) and supports live cross-window Liquid Glass blur + refraction on Android 12+.
 */
class MediaPanelActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val clear = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        enableEdgeToEdge(clear, clear)
        AppSettings.init(applicationContext)
        LiquidGlass.applyWindowBlur(window, AppSettings.state.value.islandGlass, resources.displayMetrics.density)
        DebugLog.log("Media", "player opened, known=${MediaCapsuleTracker.now.value != null}")
        setContent {
            val settings by AppSettings.state.collectAsState()
            LaunchedEffect(settings.islandGlass) {
                LiquidGlass.applyWindowBlur(window, settings.islandGlass, resources.displayMetrics.density)
            }
            MaterialTheme(colorScheme = appColors(dark = true)) {
                val now by MediaCapsuleTracker.now.collectAsState()
                now?.let {
                    Panel(
                        media = it,
                        glass = settings.islandGlass,
                        onOpenApp = { openApp(it) },
                        onClosed = ::finish,
                    )
                }
            }
        }
        lifecycleScope.launch {
            if (MediaCapsuleTracker.now.value == null) {
                AppSettings.awaitLoaded()
                MediaCapsuleTracker.refresh(this@MediaPanelActivity)
                if (MediaCapsuleTracker.now.value == null) {
                    val pkg = intent.getStringExtra(CapsuleOpenActivity.EXTRA_PACKAGE).orEmpty()
                    if (pkg.isNotEmpty()) startActivity(CapsuleMirror.openAppIntent(this@MediaPanelActivity, pkg, null))
                    finish()
                    return@launch
                }
            }
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                MediaCapsuleTracker.now.first { it == null }
                finish()
            }
        }
    }

    override fun onStart() {
        super.onStart()
        GlassIsland.setPanelOpen(true)
    }

    override fun onStop() {
        GlassIsland.setPanelOpen(false)
        super.onStop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    private fun openApp(media: MediaCapsuleTracker.NowPlaying) {
        startActivity(CapsuleMirror.openAppIntent(this, media.pkg, media.openIntent))
        finish()
    }
}

@Composable
private fun Panel(
    media: MediaCapsuleTracker.NowPlaying,
    glass: Boolean,
    onOpenApp: () -> Unit,
    onClosed: () -> Unit,
) {
    val open = remember { Animatable(0f) }
    var closing by remember { mutableStateOf(false) }
    LaunchedEffect(closing) {
        if (closing) {
            open.animateTo(0f, tween(180))
            onClosed()
        } else {
            open.animateTo(1f, spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow))
        }
    }
    BackHandler { closing = true }

    var clock by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(media) {
        clock = SystemClock.elapsedRealtime()
        while (media.playing) {
            delay(500)
            clock = SystemClock.elapsedRealtime()
        }
    }
    val cover = remember(media.cover) { media.cover?.asImageBitmap() }
    val logo = remember(media.logo) { media.logo.asImageBitmap() }
    val scrimAlpha = (if (glass) 0.16f else 0.32f) * open.value.coerceIn(0f, 1f)

    Box(
        Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = scrimAlpha))
            .clickable(remember { MutableInteractionSource() }, indication = null) { closing = true },
        contentAlignment = Alignment.TopCenter,
    ) {
        PlayerCard(
            title = media.title,
            artist = media.artist,
            cover = cover,
            logo = logo,
            accent = Color(media.accent),
            playing = media.playing,
            positionMs = CapsulePolicy.mediaPositionMs(
                media.positionMs, media.positionAtMs, clock, media.speed, media.playing, media.durationMs,
            ),
            durationMs = media.durationMs,
            canSeek = media.canSeek,
            glass = glass,
            onOpenApp = onOpenApp,
            onPrevious = MediaCapsuleTracker::previous,
            onPlayPause = MediaCapsuleTracker::playPause,
            onNext = MediaCapsuleTracker::next,
            onSeek = MediaCapsuleTracker::seekTo,
            modifier = Modifier
                .statusBarsPadding()
                .padding(horizontal = 10.dp, vertical = 4.dp)
                .widthIn(max = 440.dp)
                .graphicsLayer {
                    val t = open.value
                    scaleX = 0.34f + 0.66f * t
                    scaleY = 0.16f + 0.84f * t
                    alpha = (t * 2.5f).coerceIn(0f, 1f)
                    transformOrigin = TransformOrigin(0.5f, 0f)
                }
                .clickable(remember { MutableInteractionSource() }, indication = null) {}
                .pointerInput(Unit) {
                    detectVerticalDragGestures { _, dy -> if (dy < -12f) closing = true }
                },
        )
    }
}
