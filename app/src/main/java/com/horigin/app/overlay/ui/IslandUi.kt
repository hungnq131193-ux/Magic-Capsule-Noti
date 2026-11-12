package com.horigin.app.overlay.ui

import android.app.PendingIntent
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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.horigin.app.R
import com.horigin.app.core.AppSettings
import com.horigin.app.core.DebugLog
import com.horigin.app.core.IslandContent
import com.horigin.app.core.IslandManager
import com.horigin.app.core.IslandUiState
import com.horigin.app.core.SettingsData
import com.horigin.app.overlay.Geometry
import com.horigin.app.sources.BatterySource
import com.horigin.app.sources.MediaSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

const val BUBBLE_GAP_DP = 6

interface IslandActions {
    fun onLongPress()
    fun onNotifTap(notif: IslandContent.Notif)
    fun send(intent: PendingIntent?)
}

/** Colours and motion derived from the appearance settings. */
data class IslandStyle(
    val background: Color,
    val border: Color?,
    val content: Color,
    val dim: Color,
    val track: Color,
    val stiffness: Float,
    /** Translucent version of the island colour used under the glass sheen. */
    val glassTint: Color,
)

fun islandStyle(s: SettingsData): IslandStyle {
    val base = Color(s.bgColor)
    val light = base.luminance() > 0.5f
    val content = if (light) Color.Black else Color.White
    return IslandStyle(
        background = base.copy(alpha = s.opacity.coerceIn(30, 100) / 100f),
        border = if (s.borderColor == 0) null else Color(s.borderColor),
        content = content,
        dim = content.copy(alpha = 0.62f),
        track = content.copy(alpha = 0.22f),
        glassTint = base.copy(alpha = 0.74f),
        stiffness = when (s.animSpeed) {
            0 -> 300f
            2 -> Spring.StiffnessMedium
            else -> 750f
        },
    )
}

private val LocalStyle = staticCompositionLocalOf { islandStyle(SettingsData()) }

/** True inside the invisible measuring copy of the pill, where nothing needs to animate. */
private val LocalSizer = staticCompositionLocalOf { false }
private val Green = Color(0xFF34C759)
private val Yellow = Color(0xFFFFCC00)
private val Red = Color(0xFFFF3B30)

/** True when the "block interaction" settings say a tap on this content must be ignored. */
fun isTouchLocked(content: IslandContent?, s: SettingsData): Boolean {
    if (!s.touchLock) return false
    return when (content) {
        null -> false
        is IslandContent.Media -> s.lockMusic
        is IslandContent.Call -> s.lockCall
        is IslandContent.Progress -> s.lockProgress
        is IslandContent.Notif -> s.lockNotif
        is IslandContent.Charge -> s.lockCharge
        is IslandContent.Info -> (content.ramUsedBytes != null && s.lockRam) || (content.showDb && s.lockDb)
    }
}

@Composable
fun IslandRoot(geo: Geometry, actions: IslandActions) {
    val ui by IslandManager.uiState.collectAsState()
    val screenOn by IslandManager.screenOn.collectAsState()
    val settings by AppSettings.state.collectAsState()
    // Nothing is composed (so no animation runs) while the screen is off.
    if (!screenOn || geo.hPx <= 0) return
    MaterialTheme(colorScheme = darkColorScheme()) {
        CompositionLocalProvider(LocalStyle provides islandStyle(settings)) {
            Row(verticalAlignment = Alignment.Top) {
                val primaryState = rememberUpdatedState(ui.primary)
                val settingsState = rememberUpdatedState(settings)
                PillHost(ui, geo, primaryState, settingsState, actions)
                val secondary = ui.secondary
                if (secondary != null && !ui.expanded) {
                    Spacer(Modifier.width(BUBBLE_GAP_DP.dp))
                    Bubble(secondary, geo)
                }
            }
        }
    }
}

/** Resting pill drawn with the current appearance, for the live preview in the app. */
@Composable
fun PreviewPill(s: SettingsData, width: Dp, height: Dp, corner: Dp) {
    val style = islandStyle(s)
    val shape = RoundedCornerShape(corner)
    Row(
        Modifier
            .size(maxOf(width, 120.dp), height)
            .clip(shape)
            .background(style.background)
            .then(if (style.border != null) Modifier.border(1.5.dp, style.border, shape) else Modifier)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        GlyphIcon(Glyph.BOLT, Modifier.size(height * 0.5f), Green)
        Text("85%", color = style.content, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
    }
}

/**
 * Hosts the pill so that the overlay window is resized at most once per transition instead of on
 * every animation frame (per-frame window resizes are what makes the animation stutter).
 *
 * An invisible copy of the pill is laid out at its final size straight away, and the largest size
 * the visible pill had since the last finished animation is held. The host is as large as both:
 * growing = the window jumps to the final size once and the pill animates inside it;
 * shrinking = the window keeps its size until the animation has finished, then shrinks once.
 */
@Composable
private fun PillHost(
    ui: IslandUiState,
    geo: Geometry,
    primary: State<IslandContent?>,
    settings: State<SettingsData>,
    actions: IslandActions,
) {
    val held = remember { IntArray(2) }
    var settled by remember { mutableIntStateOf(0) }
    Layout(
        content = {
            CompositionLocalProvider(LocalSizer provides true) {
                Box(Modifier.alpha(0f)) { MainPill(ui, geo, primary, settings, actions, sizer = true) {} }
            }
            MainPill(ui, geo, primary, settings, actions, sizer = false) {
                held[0] = 0
                held[1] = 0
                settled++
            }
        },
    ) { measurables, constraints ->
        // Reading this state re-runs the measurement when a size animation finishes.
        @Suppress("UNUSED_EXPRESSION")
        settled
        val target = measurables[0].measure(constraints)
        val pill = measurables[1].measure(constraints)
        held[0] = maxOf(held[0], pill.width)
        held[1] = maxOf(held[1], pill.height)
        val w = maxOf(target.width, held[0])
        val h = maxOf(target.height, held[1])
        layout(w, h) {
            target.place((w - target.width) / 2, 0)
            pill.place((w - pill.width) / 2, 0)
        }
    }
}

@Composable
private fun MainPill(
    ui: IslandUiState,
    geo: Geometry,
    primary: State<IslandContent?>,
    settings: State<SettingsData>,
    actions: IslandActions,
    sizer: Boolean,
    onSettled: () -> Unit,
) {
    val style = LocalStyle.current
    val density = LocalDensity.current
    val restCorner = with(density) { geo.cornerPx.toDp() }
    val animatedCorner by animateDpAsState(if (ui.expanded) 28.dp else restCorner, label = "corner")
    // A pill that shows something gets an invisible touch strip underneath, reaching 12dp below the
    // status bar, so it can be tapped even where the system keeps touches inside the status bar.
    val touchPad = if (!ui.expanded && ui.primary != null) {
        with(density) { maxOf(geo.statusBarPx - (geo.yPx + geo.hPx), 0).toDp() + 12.dp }
            .takeIf { geo.yPx + geo.hPx < geo.statusBarPx + with(density) { 12.dp.roundToPx() } } ?: 0.dp
    } else {
        0.dp
    }
    if (sizer) {
        // Measured only: final size, no animation, no drawing, no touch handling.
        Box(Modifier.padding(bottom = touchPad)) { PillContent(ui, geo, actions) }
        return
    }
    val shape = RoundedCornerShape(animatedCorner)
    val glass = settings.value.glass && (ui.expanded || ui.primary is IslandContent.Notif)
    Box(
        Modifier
            // Critically damped: no overshoot, so the pill never grows past the size the window has.
            .animateContentSize(
                animationSpec = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = style.stiffness),
                finishedListener = { _, _ -> onSettled() },
            )
            .islandGestures(primary, settings, actions),
    ) {
        Box(
            Modifier
                .padding(bottom = touchPad)
                .clip(shape)
                .islandSurface(style, glass, shape),
        ) {
            PillContent(ui, geo, actions)
        }
    }
}

/**
 * Solid pill, or the glass look: a translucent tint of the island colour, a soft top-to-bottom
 * sheen, a corner highlight and a bright hairline edge. (Overlay windows cannot blur what is behind
 * a rounded shape, so the frosted effect is drawn rather than a real background blur.)
 */
private fun Modifier.islandSurface(style: IslandStyle, glass: Boolean, shape: RoundedCornerShape): Modifier =
    if (!glass) {
        background(style.background)
            .then(if (style.border != null) Modifier.border(1.5.dp, style.border, shape) else Modifier)
    } else {
        background(style.glassTint)
            .background(
                Brush.verticalGradient(
                    listOf(style.content.copy(alpha = 0.20f), style.content.copy(alpha = 0.06f), style.content.copy(alpha = 0.02f)),
                ),
            )
            .background(
                Brush.radialGradient(
                    colors = listOf(style.content.copy(alpha = 0.16f), Color.Transparent),
                    center = Offset.Zero,
                    radius = 520f,
                ),
            )
            .border(
                1.dp,
                Brush.linearGradient(
                    listOf(
                        style.content.copy(alpha = 0.60f),
                        style.content.copy(alpha = 0.10f),
                        style.content.copy(alpha = 0.32f),
                    ),
                ),
                shape,
            )
    }

@Composable
private fun PillContent(ui: IslandUiState, geo: Geometry, actions: IslandActions) {
    if (ui.expanded) Expanded(ui.primary, geo, actions) else Compact(ui.primary, geo, ui.secondary != null)
}

/** Tap: expand (or open the notification); long press: open the app. Honours "block interaction". */
private fun Modifier.islandGestures(
    primary: State<IslandContent?>,
    settings: State<SettingsData>,
    actions: IslandActions,
): Modifier = pointerInput(Unit) {
    detectTapGestures(
        onLongPress = { actions.onLongPress() },
        onTap = {
            val p = primary.value
            val locked = isTouchLocked(p, settings.value)
            DebugLog.log("Island", "tap kind=${p?.kind ?: "IDLE"} locked=$locked")
            when {
                // Blocked interaction: the pill keeps its shape and does nothing.
                locked -> Unit
                // Notification: first tap enlarges the card, the next tap opens the app.
                p is IslandContent.Notif ->
                    if (IslandManager.uiState.value.expanded) actions.onNotifTap(p) else IslandManager.setExpanded(true)
                else -> IslandManager.toggleExpanded()
            }
        },
    )
}

// ---------- Compact (pill) ----------

@Composable
private fun Compact(primary: IslandContent?, geo: Geometry, hasBubble: Boolean) {
    val style = LocalStyle.current
    val density = LocalDensity.current
    val w = with(density) { geo.wPx.toDp() }
    val h = with(density) { geo.hPx.toDp() }
    val gap = with(density) { geo.gapPx.toDp() }
    val screenW = with(density) { geo.screenWPx.toDp() }
    val inner = h - 8.dp
    // Leave room for the secondary bubble so pill + bubble never exceed the screen width.
    val bubble = if (hasBubble) h + BUBBLE_GAP_DP.dp else 0.dp
    val wide = minOf(screenW - 32.dp - bubble, 320.dp)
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
            left = { GlyphIcon(Glyph.BOLT, Modifier.size(inner * 0.8f), if (primary.charging) Green else style.dim) },
            right = { PillValue("${primary.percent}%", if (primary.charging) Green else style.content) },
        )
        is IslandContent.Notif -> SplitRow(
            width = wide,
            height = h,
            gap = gap,
            left = { IconAndText(primary.icon, primary.title, inner) },
            right = { PillText(primary.text, style.dim) },
        )
        is IslandContent.Call -> SplitRow(
            width = wide,
            height = h,
            gap = gap,
            left = { IconAndText(primary.icon, primary.name, inner) },
            right = {
                if (primary.sinceMs != null) {
                    PillValue(callTimer(primary.sinceMs), Green)
                } else {
                    GlyphIcon(Glyph.PHONE, Modifier.size(inner * 0.8f), Green)
                }
            },
        )
        is IslandContent.Progress -> SplitRow(
            width = wide,
            height = h,
            gap = gap,
            left = { IconAndText(primary.icon, primary.title, inner) },
            right = {
                if (primary.done) {
                    PillValue(stringResource(R.string.island_done), Green)
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Ring(primary.percent / 100f, Modifier.size(inner * 0.7f))
                        Spacer(Modifier.width(6.dp))
                        PillValue("${primary.percent}%", style.content)
                    }
                }
            },
        )
        is IslandContent.Info -> SplitRow(
            width = maxOf(w, gap + 150.dp),
            height = h,
            gap = gap,
            left = {
                val used = primary.ramUsedBytes
                if (used != null) {
                    PillValue(
                        stringResource(R.string.island_ram_percent, percentOf(used, primary.ramTotalBytes)),
                        style.content,
                    )
                } else {
                    PillText(stringResource(R.string.island_noise), style.dim)
                }
            },
            right = {
                val used = primary.ramUsedBytes
                when {
                    primary.showDb -> PillValue(dbText(primary.db), dbColor(primary.db, style))
                    used != null -> PillText(gigabytes(used), style.dim)
                }
            },
        )
    }
}

/** Enlarged notification: full text; tapping it again opens the app. */
@Composable
private fun NotifPanel(notif: IslandContent.Notif) {
    val style = LocalStyle.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        AppIcon(notif.icon, 40.dp)
        Spacer(Modifier.width(12.dp))
        Text(
            notif.title,
            color = style.content,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (notif.text.isNotEmpty()) {
        Spacer(Modifier.height(8.dp))
        Text(notif.text, color = style.content, fontSize = 14.sp, maxLines = 10, overflow = TextOverflow.Ellipsis)
    }
    Spacer(Modifier.height(10.dp))
    Text(stringResource(R.string.island_notif_open), color = style.dim, fontSize = 12.sp)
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
private fun PillValue(text: String, color: Color) {
    Text(text, color = color, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
}

@Composable
private fun IconAndText(icon: android.graphics.Bitmap?, text: String, size: Dp) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        AppIcon(icon, size)
        Spacer(Modifier.width(6.dp))
        PillText(text, LocalStyle.current.content)
    }
}

@Composable
private fun Art(media: IslandContent.Media, size: Dp) {
    val style = LocalStyle.current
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
        Box(Modifier.size(size).clip(shape).background(style.track), contentAlignment = Alignment.Center) {
            GlyphIcon(Glyph.NOTE, Modifier.size(size * 0.6f), style.content)
        }
    }
}

@Composable
private fun AppIcon(icon: android.graphics.Bitmap?, size: Dp) {
    if (icon != null) {
        Image(
            bitmap = icon.asImageBitmap(),
            contentDescription = null,
            modifier = Modifier.size(size).clip(RoundedCornerShape(size / 4)),
        )
    } else {
        Box(Modifier.size(size).clip(CircleShape).background(LocalStyle.current.track))
    }
}

@Composable
private fun Wave(playing: Boolean, modifier: Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        if (playing && !LocalSizer.current) {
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
private fun Ring(fraction: Float, modifier: Modifier) {
    val style = LocalStyle.current
    Canvas(modifier) {
        val stroke = size.minDimension * 0.18f
        val inset = stroke / 2
        val arcSize = Size(size.width - stroke, size.height - stroke)
        drawArc(style.track, 0f, 360f, false, Offset(inset, inset), arcSize, style = Stroke(stroke))
        drawArc(
            Green, -90f, 360f * fraction.coerceIn(0f, 1f), false, Offset(inset, inset), arcSize,
            style = Stroke(stroke, cap = StrokeCap.Round),
        )
    }
}

@Composable
private fun Bar(fraction: Float, color: Color) {
    val style = LocalStyle.current
    Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(style.track)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).fillMaxHeight().background(color))
    }
}

@Composable
private fun Bubble(content: IslandContent, geo: Geometry) {
    val style = LocalStyle.current
    val size = with(LocalDensity.current) { geo.hPx.toDp() }
    Box(
        Modifier
            .size(size)
            .clip(CircleShape)
            .background(style.background)
            .then(if (style.border != null) Modifier.border(1.5.dp, style.border, CircleShape) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        val inner = size - 8.dp
        when (content) {
            is IslandContent.Media -> Art(content, inner)
            is IslandContent.Charge ->
                GlyphIcon(Glyph.BOLT, Modifier.size(inner * 0.8f), if (content.charging) Green else style.dim)
            is IslandContent.Notif -> AppIcon(content.icon, inner)
            is IslandContent.Call -> GlyphIcon(Glyph.PHONE, Modifier.size(inner * 0.8f), Green)
            is IslandContent.Progress ->
                if (content.done) AppIcon(content.icon, inner) else Ring(content.percent / 100f, Modifier.size(inner * 0.8f))
            is IslandContent.Info -> Text(
                if (content.showDb) dbText(content.db).substringBefore(' ')
                else percentOf(content.ramUsedBytes ?: 0, content.ramTotalBytes).toString(),
                color = if (content.showDb) dbColor(content.db, style) else style.content,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

// ---------- Expanded (panel) ----------

@Composable
private fun Expanded(primary: IslandContent?, geo: Geometry, actions: IslandActions) {
    val density = LocalDensity.current
    val screenW = with(density) { geo.screenWPx.toDp() }
    // Controls start below the status bar, where touches are not taken by the system.
    val top = with(density) { maxOf(geo.statusBarPx - geo.yPx, 0).toDp() } + 12.dp
    Column(
        Modifier
            .width(if (primary is IslandContent.Notif) screenW - 16.dp else minOf(screenW - 24.dp, 360.dp))
            .padding(start = 16.dp, end = 16.dp, top = top, bottom = 14.dp),
    ) {
        when (primary) {
            is IslandContent.Media -> MediaPanel(primary)
            is IslandContent.Call -> CallPanel(primary, actions)
            is IslandContent.Progress -> ProgressPanel(primary)
            is IslandContent.Info -> InfoPanel(primary)
            is IslandContent.Notif -> NotifPanel(primary)
            is IslandContent.Charge -> BatteryPanel(primary.percent, primary.charging, unplugged = !primary.charging)
            else -> {
                val context = LocalContext.current
                val battery = remember { BatterySource.read(context) }
                BatteryPanel(battery.first, battery.second, unplugged = false)
                RecentList(actions)
            }
        }
    }
}

@Composable
private fun BatteryPanel(percent: Int, charging: Boolean, unplugged: Boolean) {
    val style = LocalStyle.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        GlyphIcon(Glyph.BOLT, Modifier.size(28.dp), if (charging) Green else style.dim)
        Spacer(Modifier.width(12.dp))
        Column {
            Text(
                stringResource(R.string.island_battery, percent),
                color = style.content,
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
                color = style.dim,
                fontSize = 13.sp,
            )
        }
    }
    Spacer(Modifier.height(8.dp))
    Text(stringResource(R.string.island_idle_hint), color = style.dim, fontSize = 12.sp)
}

/** Notifications removed by popup blocking, so the user can still read and open them. */
@Composable
private fun RecentList(actions: IslandActions) {
    val style = LocalStyle.current
    val recent by IslandManager.recent.collectAsState()
    if (recent.isEmpty()) return
    Spacer(Modifier.height(10.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(stringResource(R.string.island_recent, recent.size), color = style.dim, fontSize = 12.sp)
        Text(
            stringResource(R.string.island_recent_clear),
            color = style.content,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.clickable { IslandManager.clearRecent() },
        )
    }
    Column(Modifier.heightIn(max = 260.dp).verticalScroll(rememberScrollState())) {
        for (item in recent) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clickable {
                        IslandManager.removeRecent(item.key)
                        IslandManager.setExpanded(false)
                        actions.send(item.contentIntent)
                    }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppIcon(item.icon, 28.dp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        item.title,
                        color = style.content,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (item.text.isNotEmpty()) {
                        Text(item.text, color = style.dim, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun CallPanel(call: IslandContent.Call, actions: IslandActions) {
    val style = LocalStyle.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        AppIcon(call.icon, 44.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                call.name,
                color = style.content,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                if (call.sinceMs != null) callTimer(call.sinceMs) else call.subtitle,
                color = if (call.sinceMs != null) Green else style.dim,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
    Spacer(Modifier.height(12.dp))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
        fun act(intent: PendingIntent?) {
            IslandManager.setExpanded(false)
            actions.send(intent)
        }
        if (call.decline != null) CallButton(stringResource(R.string.island_call_decline), Red) { act(call.decline) }
        if (call.hangUp != null) CallButton(stringResource(R.string.island_call_hang_up), Red) { act(call.hangUp) }
        if (call.answer != null) CallButton(stringResource(R.string.island_call_answer), Green) { act(call.answer) }
        for (other in call.otherActions) CallButton(other.label, style.track) { act(other.intent) }
    }
}

@Composable
private fun CallButton(label: String, color: Color, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(22.dp))
            .background(color)
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun ProgressPanel(progress: IslandContent.Progress) {
    val style = LocalStyle.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        AppIcon(progress.icon, 36.dp)
        Spacer(Modifier.width(12.dp))
        Text(
            progress.title,
            color = style.content,
            fontSize = 14.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            if (progress.done) stringResource(R.string.island_done) else "${progress.percent}%",
            color = if (progress.done) Green else style.content,
            fontSize = 18.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
    Spacer(Modifier.height(10.dp))
    Bar(progress.percent / 100f, Green)
}

@Composable
private fun InfoPanel(info: IslandContent.Info) {
    val style = LocalStyle.current
    val used = info.ramUsedBytes
    if (used != null) {
        val percent = percentOf(used, info.ramTotalBytes)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.island_ram), color = style.content, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text("${gigabytes(used)} / ${gigabytes(info.ramTotalBytes)} · $percent%", color = style.dim, fontSize = 13.sp)
        }
        Spacer(Modifier.height(6.dp))
        Bar(percent / 100f, if (percent < 70) Green else if (percent < 88) Yellow else Red)
    }
    if (info.showDb) {
        if (used != null) Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.island_noise), color = style.content, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(dbText(info.db), color = dbColor(info.db, style), fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
        }
        Spacer(Modifier.height(6.dp))
        Bar((info.db ?: 0) / 100f, dbColor(info.db, style))
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(if (info.db == null) R.string.island_noise_waiting else R.string.island_noise_note),
            color = style.dim,
            fontSize = 11.sp,
        )
    }
}

@Composable
private fun MediaPanel(media: IslandContent.Media) {
    val style = LocalStyle.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        Art(media, 52.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                media.title,
                color = style.content,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(media.artist, color = style.dim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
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
    val style = LocalStyle.current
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
            thumbColor = style.content,
            activeTrackColor = style.content,
            inactiveTrackColor = style.track,
            disabledThumbColor = style.dim,
            disabledActiveTrackColor = style.dim,
            disabledInactiveTrackColor = style.track,
        ),
        modifier = Modifier.fillMaxWidth().height(28.dp),
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(formatTime((fraction.coerceIn(0f, 1f) * media.durationMs).toLong()), color = style.dim, fontSize = 11.sp)
        Text(formatTime(media.durationMs), color = style.dim, fontSize = 11.sp)
    }
}

@Composable
private fun ControlButton(glyph: Glyph, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp).clip(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        GlyphIcon(glyph, Modifier.size(22.dp), LocalStyle.current.content)
    }
}

// ---------- Formatting ----------

/** Elapsed call time, ticking once a second while the composable is on screen. */
@Composable
private fun callTimer(sinceMs: Long): String {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(sinceMs) {
        while (isActive) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    return formatTime((now - sinceMs).coerceAtLeast(0))
}

private fun dbText(db: Int?): String = if (db == null) "-- dB" else "$db dB"

private fun dbColor(db: Int?, style: IslandStyle): Color = when {
    db == null -> style.dim
    db < 55 -> Green
    db < 75 -> Yellow
    else -> Red
}

private fun percentOf(used: Long, total: Long): Int = if (total > 0) (used * 100 / total).toInt() else 0

private fun gigabytes(bytes: Long): String = "%.1f GB".format(bytes / 1_073_741_824.0)

private fun formatTime(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
