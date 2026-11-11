package com.horigin.app.overlay.ui

import android.os.SystemClock
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.horigin.app.R
import com.horigin.app.core.IslandContent
import com.horigin.app.core.IslandManager
import com.horigin.app.core.IslandUiState
import com.horigin.app.overlay.Geometry
import com.horigin.app.sources.BatterySource
import com.horigin.app.sources.MediaSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

const val BUBBLE_GAP_DP = 6

interface IslandActions {
    fun onLongPress()
    fun onNotifTap(notif: IslandContent.Notif)
}

private val Dim = Color(0xFFB0B0B8)
private val Green = Color(0xFF4CD964)

@Composable
fun IslandRoot(geo: Geometry, actions: IslandActions) {
    val ui by IslandManager.uiState.collectAsState()
    val screenOn by IslandManager.screenOn.collectAsState()
    // Nothing is composed (so no animation runs) while the screen is off.
    if (!screenOn || geo.hPx <= 0) return
    MaterialTheme(colorScheme = darkColorScheme()) {
        Row(verticalAlignment = Alignment.Top) {
            MainPill(ui, geo, actions)
            val secondary = ui.secondary
            if (secondary != null && !ui.expanded) {
                Spacer(Modifier.width(BUBBLE_GAP_DP.dp))
                Bubble(secondary, geo)
            }
        }
    }
}

@Composable
private fun MainPill(ui: IslandUiState, geo: Geometry, actions: IslandActions) {
    val density = LocalDensity.current
    val restCorner = with(density) { geo.cornerPx.toDp() }
    val corner by animateDpAsState(if (ui.expanded) 28.dp else restCorner, label = "corner")
    val primary by rememberUpdatedState(ui.primary)
    Box(
        Modifier
            .animateContentSize(spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow))
            .clip(RoundedCornerShape(corner))
            .background(Color.Black)
            .pointerInput(Unit) {
                detectTapGestures(
                    onLongPress = { actions.onLongPress() },
                    onTap = {
                        val p = primary
                        if (p is IslandContent.Notif) actions.onNotifTap(p) else IslandManager.toggleExpanded()
                    },
                )
            },
    ) {
        if (ui.expanded) Expanded(ui.primary, geo) else Compact(ui.primary, geo)
    }
}

// ---------- Compact (pill) ----------

@Composable
private fun Compact(primary: IslandContent?, geo: Geometry) {
    val density = LocalDensity.current
    val w = with(density) { geo.wPx.toDp() }
    val h = with(density) { geo.hPx.toDp() }
    val gap = with(density) { geo.gapPx.toDp() }
    val screenW = with(density) { geo.screenWPx.toDp() }
    val inner = h - 8.dp
    when (primary) {
        null -> Spacer(Modifier.size(w, h))
        is IslandContent.Media -> SplitRow(
            width = maxOf(w, gap + 104.dp),
            height = h,
            gap = gap,
            left = { Art(primary, inner) },
            right = { Wave(primary.playing, Modifier.size(22.dp, inner * 0.7f)) },
        )
        is IslandContent.Charge -> SplitRow(
            width = maxOf(w, gap + 112.dp),
            height = h,
            gap = gap,
            left = {
                GlyphIcon(Glyph.BOLT, Modifier.size(inner * 0.8f), if (primary.charging) Green else Dim)
            },
            right = {
                Text(
                    "${primary.percent}%",
                    color = if (primary.charging) Green else Color.White,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                )
            },
        )
        is IslandContent.Notif -> SplitRow(
            width = minOf(screenW - 32.dp, 320.dp),
            height = h,
            gap = gap,
            left = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(primary, inner)
                    Spacer(Modifier.width(6.dp))
                    PillText(primary.title, Color.White)
                }
            },
            right = { PillText(primary.text, Dim) },
        )
    }
}

@Composable
private fun SplitRow(
    width: Dp,
    height: Dp,
    gap: Dp,
    left: @Composable () -> Unit,
    right: @Composable () -> Unit,
) {
    Row(
        Modifier.size(width, height).padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.CenterStart) { left() }
        // Keep the middle free when the pill sits on top of the camera.
        Spacer(Modifier.width(if (gap > 0.dp) gap else 8.dp))
        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.CenterEnd) { right() }
    }
}

@Composable
private fun PillText(text: String, color: Color) {
    Text(text, color = color, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Art(media: IslandContent.Media, size: Dp) {
    val shape = RoundedCornerShape(size / 4)
    val art = media.art
    if (art != null) {
        Image(
            bitmap = art.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(size).clip(shape),
        )
    } else {
        Box(Modifier.size(size).clip(shape).background(Color(0xFF2A2A30)), contentAlignment = Alignment.Center) {
            GlyphIcon(Glyph.NOTE, Modifier.size(size * 0.6f))
        }
    }
}

@Composable
private fun AppIcon(notif: IslandContent.Notif, size: Dp) {
    val icon = notif.icon
    if (icon != null) {
        Image(
            bitmap = icon.asImageBitmap(),
            contentDescription = null,
            modifier = Modifier.size(size).clip(RoundedCornerShape(size / 4)),
        )
    } else {
        Box(Modifier.size(size).clip(CircleShape).background(Color(0xFF3A3A44)))
    }
}

@Composable
private fun Wave(playing: Boolean, modifier: Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        if (playing) {
            val transition = rememberInfiniteTransition(label = "wave")
            for (duration in listOf(420, 560, 380, 500)) {
                val fraction by transition.animateFloat(
                    initialValue = 0.25f,
                    targetValue = 1f,
                    animationSpec = infiniteRepeatable(tween(duration), RepeatMode.Reverse),
                    label = "bar",
                )
                WaveBar(fraction)
            }
        } else {
            repeat(4) { WaveBar(0.3f) }
        }
    }
}

@Composable
private fun WaveBar(fraction: Float) {
    Box(Modifier.width(3.dp).fillMaxHeight(fraction).clip(RoundedCornerShape(2.dp)).background(Green))
}

@Composable
private fun Bubble(content: IslandContent, geo: Geometry) {
    val size = with(LocalDensity.current) { geo.hPx.toDp() }
    Box(Modifier.size(size).clip(CircleShape).background(Color.Black), contentAlignment = Alignment.Center) {
        val inner = size - 8.dp
        when (content) {
            is IslandContent.Media -> Art(content, inner)
            is IslandContent.Charge -> GlyphIcon(Glyph.BOLT, Modifier.size(inner * 0.8f), if (content.charging) Green else Dim)
            is IslandContent.Notif -> AppIcon(content, inner)
        }
    }
}

// ---------- Expanded (panel) ----------

@Composable
private fun Expanded(primary: IslandContent?, geo: Geometry) {
    val density = LocalDensity.current
    val screenW = with(density) { geo.screenWPx.toDp() }
    // Controls start below the status bar, where touches are not taken by the system.
    val top = with(density) { maxOf(geo.statusBarPx - geo.yPx, 0).toDp() } + 12.dp
    Column(
        Modifier
            .width(minOf(screenW - 24.dp, 360.dp))
            .padding(start = 16.dp, end = 16.dp, top = top, bottom = 14.dp),
    ) {
        when (primary) {
            is IslandContent.Media -> MediaPanel(primary)
            is IslandContent.Charge -> BatteryPanel(primary.percent, primary.charging, unplugged = !primary.charging)
            else -> {
                val context = LocalContext.current
                val battery = remember { BatterySource.read(context) }
                BatteryPanel(battery.first, battery.second, unplugged = false)
            }
        }
    }
}

@Composable
private fun BatteryPanel(percent: Int, charging: Boolean, unplugged: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        GlyphIcon(Glyph.BOLT, Modifier.size(28.dp), if (charging) Green else Dim)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(
                stringResource(R.string.island_battery, percent),
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                stringResource(
                    when {
                        charging -> R.string.island_charging
                        unplugged -> R.string.island_unplugged
                        else -> R.string.island_on_battery
                    },
                ),
                color = Dim,
                fontSize = 13.sp,
            )
        }
    }
    Spacer(Modifier.height(8.dp))
    Text(stringResource(R.string.island_idle_hint), color = Dim, fontSize = 12.sp)
}

@Composable
private fun MediaPanel(media: IslandContent.Media) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Art(media, 52.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                media.title,
                color = Color.White,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(media.artist, color = Dim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Wave(media.playing, Modifier.size(22.dp, 20.dp))
    }
    if (media.durationMs > 0) {
        Spacer(Modifier.height(6.dp))
        SeekBar(media)
    } else {
        Spacer(Modifier.height(12.dp))
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        ControlButton(Glyph.PREVIOUS) { MediaSource.previous() }
        ControlButton(if (media.playing) Glyph.PAUSE else Glyph.PLAY) { MediaSource.playPause() }
        ControlButton(Glyph.NEXT) { MediaSource.next() }
    }
}

@Composable
private fun SeekBar(media: IslandContent.Media) {
    // Ticks at most twice a second, and only while this panel is on screen.
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(media.playing) {
        while (isActive && media.playing) {
            now = SystemClock.elapsedRealtime()
            delay(500)
        }
    }
    val elapsed = if (media.playing) ((now - media.updatedAtMs).coerceAtLeast(0) * media.speed).toLong() else 0L
    val position = (media.positionMs + elapsed).coerceIn(0L, media.durationMs)
    var dragging by remember { mutableStateOf(false) }
    var dragValue by remember { mutableFloatStateOf(0f) }
    val fraction = if (dragging) dragValue else position.toFloat() / media.durationMs

    Slider(
        value = fraction.coerceIn(0f, 1f),
        onValueChange = {
            dragging = true
            dragValue = it
        },
        onValueChangeFinished = {
            MediaSource.seekTo((dragValue * media.durationMs).toLong())
            dragging = false
        },
        enabled = media.canSeek,
        colors = SliderDefaults.colors(
            thumbColor = Color.White,
            activeTrackColor = Color.White,
            inactiveTrackColor = Color(0xFF4A4A52),
            disabledThumbColor = Dim,
            disabledActiveTrackColor = Dim,
            disabledInactiveTrackColor = Color(0xFF3A3A40),
        ),
        modifier = Modifier.fillMaxWidth().height(28.dp),
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(formatTime((fraction.coerceIn(0f, 1f) * media.durationMs).toLong()), color = Dim, fontSize = 11.sp)
        Text(formatTime(media.durationMs), color = Dim, fontSize = 11.sp)
    }
}

@Composable
private fun ControlButton(glyph: Glyph, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        GlyphIcon(glyph, Modifier.size(22.dp))
    }
}

private fun formatTime(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
