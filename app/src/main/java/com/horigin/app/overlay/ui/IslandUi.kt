package com.horigin.app.overlay.ui

import androidx.compose.animation.core.LinearEasing
import android.app.PendingIntent
import android.os.SystemClock
import androidx.compose.animation.core.Animatable
import androidx.compose.runtime.key
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.graphicsLayer
import com.horigin.app.sources.DeviceInfo
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.runtime.MutableFloatState
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.foundation.layout.offset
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
import kotlin.math.roundToInt
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Density
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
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
import com.horigin.app.sources.LunarCalendar
import com.horigin.app.sources.WeatherSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

const val BUBBLE_GAP_DP = 6

interface IslandActions {
    fun onLongPress()
    fun onNotifTap(notif: IslandContent.Notif)
    fun send(intent: PendingIntent?)
    fun openMediaApp()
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
    /** Opened island and call card drawn solid black (iPhone / OriginOS style) instead of glass. */
    val panelBlack: Boolean = false,
)

fun islandStyle(s: SettingsData, lightBackground: Boolean = false): IslandStyle {
    // On a transparent capsule the text sits directly on the screen, so it takes the opposite of
    // the background: black over a light background, white over a dark one. On black, and on the
    // frosted panels, it is always white.
    val content = if ((s.bgColor ushr 24) == 0 && lightBackground) Color.Black else Color.White
    // The island itself is solid black or has no background at all (alpha 0 = transparent).
    val transparent = (s.bgColor ushr 24) == 0
    return IslandStyle(
        background = if (transparent) Color.Transparent else Color.Black.copy(alpha = s.opacity.coerceIn(30, 100) / 100f),
        border = if (s.borderColor == 0) null else Color(s.borderColor),
        content = content,
        dim = content.copy(alpha = 0.62f),
        track = content.copy(alpha = 0.22f),
        glassTint = Color(0xFF14161B).copy(alpha = 0.90f),
        panelBlack = s.panelStyle == 1,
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
private val Blue = Color(0xFF2D9CFF)
private val Purple = Color(0xFF7B5CFF)
private val Amber = Color(0xFFFFB65E)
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
    val lightBackground by IslandManager.lightBackground.collectAsState()
    // Nothing is composed (so no animation runs) while the screen is off.
    if (!screenOn || geo.hPx <= 0) return
    // The island is sized from the camera, so its text must not grow with the phone's font size
    // setting (large fonts used to push the capsule into the signal and battery icons).
    val density = LocalDensity.current
    // Same for an enlarged "display size": never draw bigger than the phone's default scale.
    val stable = android.util.DisplayMetrics.DENSITY_DEVICE_STABLE / 160f
    val scale = if (stable > 0f) minOf(density.density, stable) else density.density
    CompositionLocalProvider(LocalDensity provides Density(scale, 1f)) {
        IslandRootContent(geo, actions, ui, settings, lightBackground)
    }
}

@Composable
private fun IslandRootContent(
    geo: Geometry,
    actions: IslandActions,
    ui: IslandUiState,
    settings: SettingsData,
    lightBackground: Boolean,
) {
    MaterialTheme(colorScheme = darkColorScheme()) {
        val transparent = (settings.bgColor ushr 24) == 0
        // A soft halo in the opposite colour keeps transparent-capsule text readable even where the
        // guess about the background is wrong (e.g. a white app bar over a dark wallpaper).
        // A tight, fully opaque halo reads almost like an outline, so the text stays visible even on
        // a background of its own colour.
        val halo = if (lightBackground) Color.White else Color.Black
        val baseText = LocalTextStyle.current
        val capsuleText = if (transparent) baseText.copy(shadow = Shadow(halo, Offset.Zero, 6f)) else baseText
        CompositionLocalProvider(
            LocalStyle provides islandStyle(settings, lightBackground),
            LocalTextStyle provides capsuleText,
        ) {
            val call = ui.primary as? IslandContent.Call
            // An opened call is not a bigger island: the island stays as it is around the camera and
            // the call card appears on its own just below it.
            if (ui.expanded && call != null) {
                CallSplit(call, geo, actions)
                return@CompositionLocalProvider
            }
            Row(verticalAlignment = Alignment.Top) {
                val primaryState = rememberUpdatedState(ui.primary)
                val settingsState = rememberUpdatedState(settings)
                val secondary = ui.secondary
                val bubbleShown = secondary != null && !ui.expanded
                // The second capsule sits on the left (the signal and battery icons are on the right);
                // an invisible twin on the right keeps the island centred on the camera.
                if (secondary != null && bubbleShown) {
                    Bubble(secondary, geo)
                    Spacer(Modifier.width(BUBBLE_GAP_DP.dp))
                }
                PillHost(ui, geo, primaryState, settingsState, actions)
                if (bubbleShown) {
                    Spacer(Modifier.width(BUBBLE_GAP_DP.dp + with(LocalDensity.current) { geo.hPx.toDp() }))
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
    // Collapsed, the capsule is anchored on the camera by its right side: the right part (one icon)
    // never changes, the left part (text) grows towards the clock. Opened panels are centred.
    val density = LocalDensity.current
    val anchored = !ui.expanded
    val rightTarget = with(density) { rightExtent(geo, ui.primary).toPx() }
    val right by animateFloatAsState(rightTarget, spring(dampingRatio = 0.82f, stiffness = 750f), label = "right")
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
        if (!anchored) {
            held[0] = minOf(maxOf(held[0], pill.width), constraints.maxWidth)
            held[1] = minOf(maxOf(held[1], pill.height), constraints.maxHeight)
            val w = maxOf(target.width, held[0])
            val h = maxOf(target.height, held[1])
            layout(w, h) {
                target.place((w - target.width) / 2, 0)
                pill.place((w - pill.width) / 2, 0)
            }
        } else {
            // Host symmetric about the camera (the window is centred on it): half = the larger of
            // the parts left and right of the camera, for the final and the animating pill.
            val rT = rightTarget.roundToInt()
            val rP = right.roundToInt()
            val halfNow = maxOf(target.width - rT, rT, pill.width - rP, rP)
            held[0] = minOf(maxOf(held[0], halfNow * 2), constraints.maxWidth)
            held[1] = minOf(maxOf(held[1], pill.height), constraints.maxHeight)
            val w = maxOf(halfNow * 2, held[0])
            val h = maxOf(target.height, held[1])
            val camera = w / 2
            layout(w, h) {
                target.place(camera + rT - target.width, 0)
                pill.place(camera + rP - pill.width, 0)
            }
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
    val density = LocalDensity.current
    val restCorner = with(density) { geo.cornerPx.toDp() }
    // Opened panels are dark frosted glass with white text; the capsule keeps the colours chosen
    // for black / transparent.
    val capsuleStyle = LocalStyle.current
    val style = if (ui.expanded) {
        capsuleStyle.copy(
            content = Color.White,
            dim = Color.White.copy(alpha = 0.62f),
            track = Color.White.copy(alpha = 0.22f),
        )
    } else {
        capsuleStyle
    }
    val animatedCorner by animateDpAsState(
        when {
            ui.expanded -> 44.dp
            else -> restCorner
        },
        label = "corner",
    )
    // The text halo is for the capsule only; on the dark glass it would just blur the letters.
    val textStyle = if (ui.expanded) LocalTextStyle.current.copy(shadow = null) else LocalTextStyle.current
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
        CompositionLocalProvider(LocalStyle provides style, LocalTextStyle provides textStyle) {
            Box(Modifier.padding(bottom = touchPad)) { PillContent(ui, geo, actions) }
        }
        return
    }
    val shape = RoundedCornerShape(animatedCorner)
    // "Frosted glass" covers everything the island shows; the idle pill around the camera stays black.
    // Anything opened is always frosted glass, so its text never mixes with the screen behind. The
    // capsule itself (notifications included) follows the black / transparent setting.
    val glass = ui.expanded
    val swipe = remember { mutableFloatStateOf(0f) }
    // Opening and closing settle without overshoot; the pill stretching out of the island for a new
    // notification (or any other content) gets a little spring.
    val damping = if (ui.expanded) Spring.DampingRatioNoBouncy else 0.82f
    // Only touch handling lives on the outer box. The rounded surface itself is what animates its
    // size, centred on the camera, so the pill visibly stretches out of the island and back.
    Box(Modifier.islandGestures(primary, settings, actions, swipe)) {
        Box(
            Modifier
                .padding(bottom = touchPad)
                // Follows the finger a little and fades while the capsule is being swiped away.
                .graphicsLayer {
                    translationX = swipe.floatValue * 0.5f
                    alpha = 1f - (kotlin.math.abs(swipe.floatValue) / (SWIPE_DISMISS_DP * this.density * 2f)).coerceIn(0f, 0.75f)
                }
                // Order matters: the rounded surface wraps the size animation, so it is the pill
                // shape itself that grows and shrinks (not a full-size pill behind a moving crop).
                .clip(shape)
                .islandSurface(style, glass, shape)
                .animateContentSize(
                    animationSpec = spring(dampingRatio = damping, stiffness = style.stiffness),
                    alignment = if (ui.expanded) Alignment.TopCenter else Alignment.TopEnd,
                    finishedListener = { _, _ -> onSettled() },
                ),
        ) {
            CompositionLocalProvider(LocalStyle provides style, LocalTextStyle provides textStyle) { PillContent(ui, geo, actions) }
        }
    }
}

/**
 * Solid pill, or clear "liquid glass": the background stays visible through a light tint, with a
 * soft sheen, a faint thickness glow inside the edge and a bright refracting rim (strong at the
 * top-left and bottom-right, like light caught by a curved glass edge). No colour pools and no
 * animation. (Overlay windows cannot blur what is behind a rounded shape, so this is drawn glass.)
 */
private fun Modifier.islandSurface(style: IslandStyle, glass: Boolean, shape: RoundedCornerShape): Modifier =
    if (!glass) {
        background(style.background)
            .then(if (style.border != null) Modifier.border(1.5.dp, style.border, shape) else Modifier)
    } else if (style.panelBlack) {
        // Solid black like the iPhone / OriginOS island, with a hairline so it stays visible on a
        // black screen.
        background(Color.Black).border(0.8.dp, Color.White.copy(alpha = 0.10f), shape)
    } else {
        drawWithContent {
            val w = size.width
            val h = size.height
            // Frosted body: nearly opaque, so nothing behind the island reads through it.
            drawRect(style.glassTint)
            // Milky veil: brighter at the top, fading out, with a little depth along the bottom.
            drawRect(
                Brush.verticalGradient(
                    0f to Color.White.copy(alpha = 0.20f),
                    0.30f to Color.White.copy(alpha = 0.08f),
                    0.70f to Color.White.copy(alpha = 0.03f),
                    1f to Color.Black.copy(alpha = 0.14f),
                ),
            )
            // A soft diagonal streak of light across the glass.
            drawRect(
                Brush.linearGradient(
                    0f to Color.Transparent,
                    0.38f to Color.White.copy(alpha = 0.07f),
                    0.50f to Color.White.copy(alpha = 0.02f),
                    1f to Color.Transparent,
                    start = Offset(0f, 0f),
                    end = Offset(w, h),
                ),
            )

            drawContent()

            val outline = shape.createOutline(size, layoutDirection, this)
            // Thickness of the glass: a wide, very soft band just inside the edge.
            drawOutline(outline, Color.White.copy(alpha = 0.06f), style = Stroke(12.dp.toPx()))
            // Bright rim, strongest top-left and bottom-right (half of the stroke is clipped away).
            drawOutline(
                outline,
                Brush.linearGradient(
                    0f to Color.White.copy(alpha = 0.90f),
                    0.30f to Color.White.copy(alpha = 0.22f),
                    0.70f to Color.White.copy(alpha = 0.14f),
                    1f to Color.White.copy(alpha = 0.60f),
                    start = Offset(0f, 0f),
                    end = Offset(w, h),
                ),
                style = Stroke(2.2.dp.toPx()),
            )
        }
    }

@Composable
private fun PillContent(ui: IslandUiState, geo: Geometry, actions: IslandActions) {
    if (LocalSizer.current) {
        if (ui.expanded) Expanded(ui.primary, geo, actions) else Compact(ui.primary, geo, ui.secondary != null)
        return
    }
    // Content dissolves in (blur + fade) whenever the pill opens or closes.
    key(ui.expanded, ui.primary?.kind) {
        val progress = remember { Animatable(0f) }
        // The pill stretches out of the island first; its content then comes into focus.
        LaunchedEffect(Unit) { progress.animateTo(1f, tween(durationMillis = 300, delayMillis = 90)) }
        Box(
            Modifier
                .graphicsLayer {
                    alpha = progress.value
                    val scale = 0.78f + 0.22f * progress.value
                    scaleX = scale
                    scaleY = scale
                }
                .blur(((1f - progress.value) * 10f).dp),
        ) {
            if (ui.expanded) Expanded(ui.primary, geo, actions) else Compact(ui.primary, geo, ui.secondary != null)
        }
    }
}

/**
 * Tap: expand (or open the notification); long press: open the app; double tap on a transparent
 * capsule: swap the text colour for the app behind it. Honours "block interaction".
 */
private fun Modifier.islandGestures(
    primary: State<IslandContent?>,
    settings: State<SettingsData>,
    actions: IslandActions,
    swipe: MutableFloatState,
): Modifier = pointerInput((settings.value.bgColor ushr 24) == 0) {
    // Double tap only on a transparent capsule (the only one whose text colour is guessed), so the
    // single tap stays instant on a coloured capsule.
    val transparent = (settings.value.bgColor ushr 24) == 0
    detectTapGestures(
        onLongPress = { actions.onLongPress() },
        onDoubleTap = if (!transparent) null else { _ ->
            if (!isTouchLocked(primary.value, settings.value) && !IslandManager.uiState.value.expanded) {
                IslandManager.flipTextColour()
            }
        },
        onTap = {
            val p = primary.value
            val locked = isTouchLocked(p, settings.value)
            DebugLog.log("Island", "tap kind=${p?.kind ?: "IDLE"} locked=$locked")
            when {
                // Blocked interaction: the pill keeps its shape and does nothing.
                locked -> Unit
                // Notification: the phone's own banner shows the message; the capsule opens the app.
                p is IslandContent.Notif -> actions.onNotifTap(p)
                // Opened call card: a tap outside its buttons goes to the call app.
                p is IslandContent.Call && IslandManager.uiState.value.expanded -> {
                    IslandManager.setExpanded(false)
                    actions.send(p.contentIntent)
                }
                // Opened music panel: a tap outside its buttons goes to the app that is playing.
                p is IslandContent.Media && IslandManager.uiState.value.expanded -> actions.openMediaApp()
                else -> IslandManager.toggleExpanded()
            }
        },
    )
}.pointerInput(Unit) {
    // Swipe sideways (or up) on a capsule to make it go away while its app keeps running.
    val threshold = SWIPE_DISMISS_DP * density
    var dx = 0f
    var dy = 0f
    fun finish(commit: Boolean) {
        val p = primary.value
        val go = commit && p != null && !IslandManager.uiState.value.expanded && !isTouchLocked(p, settings.value) &&
            (kotlin.math.abs(dx) > threshold || dy < -threshold)
        if (go && p != null) {
            DebugLog.log("Island", "swiped away kind=${p.kind}")
            IslandManager.dismiss(p.kind)
        }
        dx = 0f
        dy = 0f
        swipe.floatValue = 0f
    }
    detectDragGestures(
        onDragStart = {
            dx = 0f
            dy = 0f
        },
        onDragEnd = { finish(true) },
        onDragCancel = { finish(false) },
    ) { change, drag ->
        change.consume()
        dx += drag.x
        dy += drag.y
        if (primary.value != null && !IslandManager.uiState.value.expanded) swipe.floatValue = dx
    }
}

private const val SWIPE_DISMISS_DP = 44

// ---------- Compact (pill) ----------

/** Gap kept free over the camera, and padding at the capsule ends. */
private val PILL_PAD = 10.dp

private fun middleOf(geo: Geometry, density: Density): Dp =
    with(density) { geo.gapPx.toDp() }.let { if (it > 0.dp) it else 10.dp }

/**
 * Distance from the camera centre to the right end of the capsule: half the idle pill, or (with
 * content) the camera gap, one icon and the end padding.
 */
@Composable
private fun rightExtent(geo: Geometry, primary: IslandContent?): Dp {
    val density = LocalDensity.current
    val w = with(density) { geo.wPx.toDp() }
    val h = with(density) { geo.hPx.toDp() }
    if (primary == null) return w / 2
    return maxOf(w / 2, middleOf(geo, density) / 2 + (h - 8.dp) + PILL_PAD)
}

@Composable
private fun Compact(primary: IslandContent?, geo: Geometry, hasBubble: Boolean) {
    // Text size picked by the user (Appearance), applied only to the closed capsule.
    val settings by AppSettings.state.collectAsState()
    val textScale = settings.textScale
    val density = LocalDensity.current
    CompositionLocalProvider(LocalDensity provides Density(density.density, textScale / 100f)) {
        CompactContent(primary, geo, hasBubble)
    }
}

@Composable
private fun CompactContent(primary: IslandContent?, geo: Geometry, hasBubble: Boolean) {
    val style = LocalStyle.current
    val density = LocalDensity.current
    val w = with(density) { geo.wPx.toDp() }
    val h = with(density) { geo.hPx.toDp() }
    val screenW = with(density) { geo.screenWPx.toDp() }
    val inner = h - 8.dp
    val middle = middleOf(geo, density)
    // The window is centred on the camera, so the left part may reach at most as far as the camera
    // is from the nearer screen edge (minus the bubble and a margin); it is also kept short of the clock.
    val camera = screenW / 2 + with(density) { geo.xPx.toDp() }
    val bubble = if (hasBubble) h + BUBBLE_GAP_DP.dp else 0.dp
    val maxLeft = minOf(minOf(camera, screenW - camera) - 12.dp - bubble, 170.dp)
    val right = rightExtent(geo, primary)
    @Composable
    fun row(left: @Composable () -> Unit, icon: @Composable () -> Unit) =
        SplitRow(h, middle, inner, w / 2, maxLeft, right, left, icon)
    when (primary) {
        null -> Spacer(Modifier.size(w, h))
        is IslandContent.Media -> row(
            { Wave(primary.playing, Modifier.size(22.dp, inner * 0.7f)) },
            { Art(primary, inner) },
        )
        is IslandContent.Charge -> row(
            { PillValue("${primary.percent}%", if (primary.charging) Green else style.content) },
            { MiniGauge(primary.percent / 100f, if (primary.charging) Green else Blue, "${primary.percent}", inner) },
        )
        // New notification: the capsule blooms out to the app's name (left) and logo (right) only.
        is IslandContent.Notif -> row(
            {
                Text(
                    primary.app.ifEmpty { stringResource(R.string.notif_hidden_title) },
                    color = style.content,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            { AppIcon(primary.icon, inner) },
        )
        is IslandContent.Call -> row(
            {
                if (primary.sinceMs != null) {
                    PillValue(callTimer(primary.sinceMs), Green)
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CallIcon(R.drawable.ic_call_answer, Green, inner * 0.62f)
                        Spacer(Modifier.width(5.dp))
                        PillText(primary.name, style.content)
                    }
                }
            },
            { AppIcon(primary.avatar ?: primary.icon, inner) },
        )
        is IslandContent.Progress -> row(
            {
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
            { AppIcon(primary.icon, inner) },
        )
        is IslandContent.Info -> if (primary.lunarTurn && primary.lunar != null) {
            val lunar = primary.lunar
            row(
                { PillValue(lunarShort(lunar), style.content) },
                { MoonPhase(lunar, style.content, Modifier.size(inner * 0.86f)) },
            )
        } else {
            val used = primary.ramUsedBytes
            val ramPercent = percentOf(used ?: 0, primary.ramTotalBytes)
            val weather = primary.weather
            row(
                {
                    when {
                        primary.showDb -> PillValue(dbText(primary.db), style.content)
                        weather != null -> PillValue(weatherShort(weather), style.content)
                        else -> PillValue(stringResource(R.string.island_ram_percent_short, ramPercent), style.content)
                    }
                },
                {
                    when {
                        used != null -> MiniGauge(ramPercent / 100f, Purple, "$ramPercent", inner)
                        primary.showDb ->
                            MiniGauge((primary.db ?: 0) / 100f, dbColor(primary.db, style), "${primary.db ?: "--"}", inner)
                        // Weather: an icon for the current conditions (the temperature is on the left).
                        weather != null -> WeatherIcon(weatherKind(weather), style.content, Modifier.size(inner))
                    }
                },
            )
        }
    }
}

/** "15/10 ÂL"; a leap month is marked "n" (e.g. "3/6n ÂL"). */
@Composable
private fun lunarShort(d: LunarCalendar.LunarDate): String =
    stringResource(R.string.island_lunar_short, d.day, d.month).let { if (d.leap) it.replaceFirst(" ", "n ") else it }

/** "18° Mưa 1h" when rain is expected soon, otherwise "18° Nhiều mây". */
@Composable
private fun weatherShort(weather: WeatherSource.Weather): String {
    val rain = weather.rainInHours
    return if (rain != null) {
        stringResource(R.string.weather_short_rain, weather.tempC, maxOf(rain, 1))
    } else {
        "${weather.tempC}° " + stringResource(WeatherSource.label(weather.code))
    }
}

/**
 * Capsule content around the camera: text on the left (growing towards the clock), one icon on the
 * right (fixed size, so the capsule never reaches further towards the signal icons). The camera
 * sits [rightExt] from the right end; the left part is at least [minLeft] and at most [maxLeft].
 */
@Composable
private fun SplitRow(
    height: Dp,
    middle: Dp,
    iconSlot: Dp,
    minLeft: Dp,
    maxLeft: Dp,
    rightExt: Dp,
    left: @Composable () -> Unit,
    right: @Composable () -> Unit,
) {
    Layout(
        content = {
            Box(contentAlignment = Alignment.CenterEnd) { left() }
            Box(contentAlignment = Alignment.Center) { right() }
        },
        modifier = Modifier.height(height),
    ) { measurables, constraints ->
        val pad = PILL_PAD.roundToPx()
        val half = middle.roundToPx() / 2
        val rExt = rightExt.roundToPx()
        val leftRoom = (maxLeft.roundToPx() - half - pad).coerceAtLeast(0)
        val l = measurables[0].measure(androidx.compose.ui.unit.Constraints(maxWidth = leftRoom, maxHeight = constraints.maxHeight))
        val slot = iconSlot.roundToPx()
        val r = measurables[1].measure(androidx.compose.ui.unit.Constraints(maxWidth = slot, maxHeight = constraints.maxHeight))
        val leftExt = maxOf(pad + l.width + half, minLeft.roundToPx())
        val w = leftExt + rExt
        val h = constraints.maxHeight
        layout(w, h) {
            l.place(leftExt - half - l.width, (h - l.height) / 2)
            r.place(leftExt + half + (slot - r.width) / 2, (h - r.height) / 2)
        }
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
            is IslandContent.Call -> CallIcon(R.drawable.ic_call_answer, Green, inner * 0.72f)
            is IslandContent.Progress ->
                if (content.done) AppIcon(content.icon, inner) else Ring(content.percent / 100f, Modifier.size(inner * 0.8f))
            is IslandContent.Info -> if (content.lunarTurn && content.lunar != null) {
                MoonPhase(content.lunar, style.content, Modifier.size(inner * 0.86f))
            } else if (content.weather != null && content.ramUsedBytes == null && !content.showDb) {
                WeatherIcon(weatherKind(content.weather), style.content, Modifier.size(inner))
            } else Text(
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

// ---------- Opened island (panel) ----------

@Composable
private fun Expanded(primary: IslandContent?, geo: Geometry, actions: IslandActions) {
    val density = LocalDensity.current
    val screenW = with(density) { geo.screenWPx.toDp() }
    // Content starts below the status bar: the system draws its icons over the top of the island
    // there and keeps the touches.
    val top = with(density) { maxOf(geo.statusBarPx - geo.yPx, 0).toDp() } + 10.dp
    Column(
        Modifier
            // Full screen width (a hair of margin so the rounded rim is not cut by the screen edge).
            .width(screenW - 16.dp)
            .padding(start = 20.dp, end = 20.dp, top = top, bottom = 18.dp),
    ) {
        when (primary) {
            is IslandContent.Media -> MediaPanel(primary)
            is IslandContent.Call -> CallPanel(primary, actions)
            is IslandContent.Progress -> ProgressPanel(primary)
            is IslandContent.Info -> InfoPanel(primary)
            is IslandContent.Notif -> NotifPanel(primary)
            is IslandContent.Charge, null -> {
                BatteryPanel()
                RecentList(actions)
            }
        }
    }
}

/** One island row: gauge or icon, bold title with a grey line under it, optional trailing element. */
@Composable
private fun PanelRow(
    title: String,
    subtitle: String,
    titleLines: Int = 1,
    subtitleLines: Int = 1,
    subtitleColor: Color? = null,
    trailing: (@Composable () -> Unit)? = null,
    leading: @Composable () -> Unit,
) {
    val style = LocalStyle.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        leading()
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title,
                color = style.content,
                fontSize = 17.sp,
                lineHeight = 21.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = titleLines,
                overflow = TextOverflow.Ellipsis,
            )
            if (subtitle.isNotEmpty()) {
                Text(
                    subtitle,
                    color = subtitleColor ?: style.dim,
                    fontSize = 13.sp,
                    lineHeight = 17.sp,
                    maxLines = subtitleLines,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(12.dp))
            trailing()
        }
    }
}

/** Circular gauge: coloured arc on a faint ring with a value (and a tiny label) in the middle. */
@Composable
private fun Gauge(fraction: Float, color: Color, value: String, label: String, size: Dp = 54.dp) {
    val style = LocalStyle.current
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val stroke = this.size.minDimension * 0.085f
            val inset = stroke / 2
            val arc = Size(this.size.width - stroke, this.size.height - stroke)
            drawArc(style.track, 0f, 360f, false, Offset(inset, inset), arc, style = Stroke(stroke))
            drawArc(
                color, -90f, 360f * fraction.coerceIn(0f, 1f), false, Offset(inset, inset), arc,
                style = Stroke(stroke, cap = StrokeCap.Round),
            )
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                value,
                color = style.content,
                fontSize = if (value.length > 4) 11.sp else 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
            if (label.isNotEmpty()) {
                Text(label, color = color, fontSize = 8.sp, fontWeight = FontWeight.Medium, maxLines = 1)
            }
        }
    }
}

/** Small gauge for the left side of the pill. */
@Composable
private fun MiniGauge(fraction: Float, color: Color, value: String, size: Dp) {
    val style = LocalStyle.current
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val stroke = this.size.minDimension * 0.11f
            val inset = stroke / 2
            val arc = Size(this.size.width - stroke, this.size.height - stroke)
            drawArc(style.track, 0f, 360f, false, Offset(inset, inset), arc, style = Stroke(stroke))
            drawArc(
                color, -90f, 360f * fraction.coerceIn(0f, 1f), false, Offset(inset, inset), arc,
                style = Stroke(stroke, cap = StrokeCap.Round),
            )
        }
        Text(value, color = style.content, fontSize = 8.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

/** Battery power, temperature and level; refreshed every 2 s while the island is open. */
@Composable
private fun BatteryPanel() {
    val context = LocalContext.current
    var battery by remember { mutableStateOf(DeviceInfo.battery(context)) }
    if (!LocalSizer.current) {
        LaunchedEffect(Unit) {
            while (isActive) {
                delay(2000)
                battery = DeviceInfo.battery(context)
            }
        }
    }
    val accent = if (battery.charging) Green else Blue
    val power = battery.powerW?.let { (if (battery.charging) "+" else "-") + "%.1fW".format(it) }
    val temp = battery.temperatureC?.let { "%.1f°C".format(it) }
    val state = stringResource(if (battery.charging) R.string.island_charging else R.string.island_power_use)
    PanelRow(
        title = listOfNotNull(power ?: stringResource(R.string.island_battery, battery.percent), temp)
            .joinToString(" • "),
        subtitle = listOfNotNull(state, stringResource(R.string.island_battery, battery.percent), temp)
            .joinToString(" • "),
        trailing = { Gauge(battery.percent / 100f, Color.White, "${battery.percent}%", "", 52.dp) },
    ) {
        Gauge(battery.percent / 100f, accent, power ?: "${battery.percent}%", if (power != null) "${battery.percent}%" else "")
    }
}

/** Notifications removed by popup blocking, so the user can still read and open them. */
@Composable
private fun RecentList(actions: IslandActions) {
    val style = LocalStyle.current
    val recent by IslandManager.recent.collectAsState()
    if (recent.isEmpty()) return
    Spacer(Modifier.height(12.dp))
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

/**
 * Opened notification, laid out like the iPhone / OriginOS island: rounded app icon, the app name
 * as a small caption, bold title, the full message, and a grabber-style hint at the bottom.
 */
@Composable
private fun NotifPanel(notif: IslandContent.Notif) {
    val style = LocalStyle.current
    Row(verticalAlignment = Alignment.Top) {
        Box(Modifier.padding(top = 2.dp)) { AppIcon(notif.icon, 42.dp) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            if (notif.app.isNotEmpty()) {
                Text(notif.app, color = style.dim, fontSize = 12.sp, lineHeight = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(1.dp))
            }
            Text(
                notif.title,
                color = style.content,
                fontSize = 16.sp,
                lineHeight = 20.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (notif.text.isNotEmpty()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    notif.text,
                    color = style.content.copy(alpha = 0.82f),
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    maxLines = 8,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
    Spacer(Modifier.height(12.dp))
    Box(
        Modifier
            .fillMaxWidth()
            .height(38.dp)
            .clip(RoundedCornerShape(19.dp))
            .background(style.content.copy(alpha = 0.12f)),
        contentAlignment = Alignment.Center,
    ) {
        Text(stringResource(R.string.island_tap_to_open), color = style.content, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun CallPanel(call: IslandContent.Call, actions: IslandActions) {
    val style = LocalStyle.current
    fun act(intent: PendingIntent?) {
        IslandManager.setExpanded(false)
        actions.send(intent)
    }
    val timer = call.sinceMs?.let { callTimer(it) }
    val status = when {
        call.incoming && call.app.isNotEmpty() -> stringResource(R.string.island_call_incoming_app, call.app)
        call.incoming -> stringResource(R.string.island_call_incoming)
        timer != null -> timer
        else -> call.subtitle.ifEmpty { call.app }
    }
    PanelRow(
        title = call.name.ifEmpty { call.app },
        subtitle = status,
        subtitleColor = if (call.incoming) Amber else if (timer != null) Green else null,
        trailing = {
            Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                if (call.decline != null) RoundCallButton(Red, R.drawable.ic_call_end) { act(call.decline) }
                if (call.hangUp != null && !call.incoming) RoundCallButton(Red, R.drawable.ic_call_end) { act(call.hangUp) }
                if (call.answer != null && call.incoming) RoundCallButton(Green, R.drawable.ic_call_answer) { act(call.answer) }
            }
        },
    ) {
        val avatar = call.avatar
        if (avatar != null) {
            Image(
                bitmap = avatar.asImageBitmap(),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)),
            )
        } else {
            AppIcon(call.icon, 52.dp)
        }
    }
    if (call.otherActions.isNotEmpty()) {
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            for (other in call.otherActions) {
                Box(
                    Modifier
                        .clip(RoundedCornerShape(20.dp))
                        .background(style.track)
                        .clickable { act(other.intent) }
                        .padding(horizontal = 16.dp, vertical = 9.dp),
                ) {
                    Text(other.label, color = style.content, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
        }
    }
}

/** Round call button: red with the face-down handset to hang up, green with the upright one to answer. */
@Composable
private fun RoundCallButton(color: Color, icon: Int, onClick: () -> Unit) {
    Box(
        Modifier.size(52.dp).clip(CircleShape).background(color).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        CallIcon(icon, Color.White, 28.dp)
    }
}

@Composable
private fun CallIcon(icon: Int, tint: Color, size: Dp) {
    Image(
        painter = painterResource(icon),
        contentDescription = null,
        colorFilter = ColorFilter.tint(tint),
        modifier = Modifier.size(size),
    )
}

/**
 * Opened call: the island keeps its place and size around the camera, and a separate call card
 * (solid, crisp, no rim) slides down just below the status bar.
 */
@Composable
private fun CallSplit(call: IslandContent.Call, geo: Geometry, actions: IslandActions) {
    val density = LocalDensity.current
    val screenW = with(density) { geo.screenWPx.toDp() }
    // The window is centred on the screen while open; this puts the island back on the camera.
    val shift = with(density) { geo.xPx.toDp() }
    val belowBar = with(density) { maxOf(geo.statusBarPx - geo.yPx - geo.hPx, 0).toDp() } + 8.dp
    val capsuleStyle = LocalStyle.current
    val appear = remember(call.key) { Animatable(0f) }
    LaunchedEffect(call.key) { appear.animateTo(1f, spring(dampingRatio = 0.82f, stiffness = 520f)) }
    Column(Modifier.width(screenW - 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        val capsuleRight = rightExtent(geo, call)
        Box(
            Modifier
                .offset(x = shift)
                .cameraAnchored(capsuleRight)
                .clip(RoundedCornerShape(with(density) { geo.cornerPx.toDp() }))
                .background(capsuleStyle.background)
                .pointerInput(Unit) { detectTapGestures { IslandManager.setExpanded(false) } },
        ) {
            Compact(call, geo, hasBubble = false)
        }
        Spacer(Modifier.height(belowBar))
        val cardStyle = capsuleStyle.copy(
            content = Color.White,
            dim = Color.White.copy(alpha = 0.66f),
            track = Color.White.copy(alpha = 0.18f),
        )
        CompositionLocalProvider(
            LocalStyle provides cardStyle,
            LocalTextStyle provides LocalTextStyle.current.copy(shadow = null),
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        val t = appear.value
                        alpha = t.coerceIn(0f, 1f)
                        translationY = (1f - t) * -28.dp.toPx()
                        scaleX = 0.94f + 0.06f * t
                        scaleY = 0.94f + 0.06f * t
                    }
                    .clip(CallCardShape)
                    .then(
                        if (capsuleStyle.panelBlack) {
                            Modifier.background(Color.Black).border(0.8.dp, Color.White.copy(alpha = 0.10f), CallCardShape)
                        } else {
                            Modifier.callGlass(CallCardShape)
                        },
                    )
                    .pointerInput(call.key) {
                        detectTapGestures {
                            IslandManager.setExpanded(false)
                            actions.send(call.contentIntent)
                        }
                    }
                    .padding(start = 14.dp, end = 12.dp, top = 12.dp, bottom = 12.dp),
            ) {
                Column { CallCard(call, actions) }
            }
        }
    }
}

private val CallCardShape = RoundedCornerShape(40.dp)

/** Shifts a capsule centred in its slot so that its camera point (rightExt from its right end) is centred. */
private fun Modifier.cameraAnchored(rightExt: Dp): Modifier = layout { measurable, constraints ->
    val p = measurable.measure(constraints)
    val dx = rightExt.roundToPx() - p.width / 2
    layout(p.width, p.height) { p.place(dx, 0) }
}

/**
 * Frosted grey glass for the call card: an opaque enough body that nothing behind it can be read,
 * a milky light at the top and a thin, soft rim.
 */
private fun Modifier.callGlass(shape: RoundedCornerShape): Modifier = drawWithContent {
    val w = size.width
    val h = size.height
    drawRect(Color(0xFF34363D).copy(alpha = 0.93f))
    drawRect(
        Brush.verticalGradient(
            0f to Color.White.copy(alpha = 0.16f),
            0.45f to Color.White.copy(alpha = 0.06f),
            1f to Color.White.copy(alpha = 0.02f),
        ),
    )
    drawRect(
        Brush.linearGradient(
            0f to Color.Transparent,
            0.40f to Color.White.copy(alpha = 0.06f),
            1f to Color.Transparent,
            start = Offset(0f, 0f),
            end = Offset(w, h),
        ),
    )
    drawContent()
    val outline = shape.createOutline(size, layoutDirection, this)
    drawOutline(
        outline,
        Brush.linearGradient(
            0f to Color.White.copy(alpha = 0.42f),
            0.5f to Color.White.copy(alpha = 0.14f),
            1f to Color.White.copy(alpha = 0.30f),
            start = Offset(0f, 0f),
            end = Offset(w, h),
        ),
        style = Stroke(1.2.dp.toPx()),
    )
}

/**
 * Call card in the iPhone / OriginOS island layout: round caller picture (with the app badge), a
 * small caption (app, or the running timer) over the name, and round red / green buttons on the
 * right. The green one breathes gently while the phone is ringing. Extra actions follow as pills.
 */
@Composable
private fun CallCard(call: IslandContent.Call, actions: IslandActions) {
    fun act(intent: PendingIntent?) {
        IslandManager.setExpanded(false)
        actions.send(intent)
    }
    val timer = call.sinceMs?.let { callTimer(it) }
    val caption = when {
        timer != null && !call.incoming -> timer
        call.app.isNotEmpty() -> call.app
        else -> stringResource(R.string.island_call_phone)
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(52.dp)) {
            val avatar = call.avatar
            if (avatar != null) {
                Image(
                    bitmap = avatar.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(50.dp).clip(CircleShape),
                )
                if (call.icon != null) {
                    Box(Modifier.align(Alignment.BottomEnd)) { AppIcon(call.icon, 18.dp) }
                }
            } else {
                Box(
                    Modifier.size(50.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.16f)),
                    contentAlignment = Alignment.Center,
                ) { AppIcon(call.icon, 30.dp) }
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                caption,
                color = if (timer != null && !call.incoming) Green else Color.White.copy(alpha = 0.60f),
                fontSize = 13.sp,
                lineHeight = 16.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                call.name.ifEmpty { call.app },
                color = Color.White,
                fontSize = 19.sp,
                lineHeight = 23.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
            if (call.incoming) {
                if (call.decline != null) IslandCallButton(Red, R.drawable.ic_call_end) { act(call.decline) }
                if (call.answer != null) IslandCallButton(Green, R.drawable.ic_call_answer, breathe = true) { act(call.answer) }
            } else if (call.hangUp != null) {
                IslandCallButton(Red, R.drawable.ic_call_end) { act(call.hangUp) }
            }
        }
    }
    if (call.otherActions.isNotEmpty()) {
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            for (other in call.otherActions) {
                Box(
                    Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Color.White.copy(alpha = 0.14f))
                        .clickable { act(other.intent) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(other.label, color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                }
            }
        }
    }
}

/** Round 50dp call button; [breathe] adds a soft pulsing halo (for Answer while ringing). */
@Composable
private fun IslandCallButton(color: Color, icon: Int, breathe: Boolean = false, onClick: () -> Unit) {
    val pulse = if (breathe && !LocalSizer.current) {
        val t = rememberInfiniteTransition(label = "pulse")
        t.animateFloat(
            0f, 1f,
            infiniteRepeatable(tween(1400, easing = LinearEasing), RepeatMode.Restart),
            label = "pulse",
        ).value
    } else {
        0f
    }
    Box(Modifier.size(50.dp), contentAlignment = Alignment.Center) {
        if (breathe) {
            Box(
                Modifier
                    .size(50.dp)
                    .graphicsLayer {
                        val k = 1f + 0.32f * pulse
                        scaleX = k
                        scaleY = k
                        alpha = 0.45f * (1f - pulse)
                    }
                    .clip(CircleShape)
                    .background(color),
            )
        }
        Box(
            Modifier.size(50.dp).clip(CircleShape).background(color).clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) { CallIcon(icon, Color.White, 26.dp) }
    }
}

@Composable
private fun ProgressPanel(progress: IslandContent.Progress) {
    PanelRow(
        title = progress.title,
        subtitle = if (progress.done) {
            stringResource(R.string.island_done)
        } else {
            stringResource(R.string.island_progress_sub, progress.percent)
        },
        subtitleColor = if (progress.done) Green else null,
        trailing = { AppIcon(progress.icon, 40.dp) },
    ) {
        Gauge(progress.percent / 100f, Green, "${progress.percent}%", "")
    }
}

@Composable
private fun InfoPanel(info: IslandContent.Info) {
    val style = LocalStyle.current
    val used = info.ramUsedBytes
    val weather = info.weather
    if (weather != null) {
        val rain = weather.rainInHours
        PanelRow(
            title = listOf(weather.place, "${weather.tempC}°C", stringResource(WeatherSource.label(weather.code)))
                .filter { it.isNotBlank() }.joinToString(" • "),
            subtitle = stringResource(R.string.weather_feels, weather.feelsC) + " • " + if (rain != null) {
                stringResource(R.string.weather_rain_warning, maxOf(rain, 1), weather.rainProbability)
            } else {
                stringResource(R.string.weather_humidity, weather.humidity)
            },
            subtitleLines = 2,
        ) { WeatherIcon(weatherKind(weather), style.content, Modifier.size(54.dp)) }
        if (used != null || info.showDb) Spacer(Modifier.height(14.dp))
    }
    if (used != null) {
        val percent = percentOf(used, info.ramTotalBytes)
        PanelRow(
            title = stringResource(R.string.island_ram_title, percent),
            subtitle = stringResource(
                R.string.island_ram_sub,
                gigabytesPlain(used),
                gigabytesPlain(info.ramTotalBytes),
                gigabytesPlain(info.ramTotalBytes - used),
            ),
        ) { Gauge(percent / 100f, Purple, "$percent%", "RAM") }
    }
    if (info.showDb) {
        if (used != null) Spacer(Modifier.height(14.dp))
        val db = info.db
        val color = dbColor(db, style)
        PanelRow(
            title = if (db == null) {
                stringResource(R.string.island_noise)
            } else {
                stringResource(R.string.island_noise_title, db, stringResource(noiseLabel(db)))
            },
            subtitle = when {
                db == null -> stringResource(R.string.island_noise_waiting)
                info.dbAverage != null && info.dbPeak != null ->
                    stringResource(R.string.island_noise_sub, info.dbAverage, info.dbPeak)
                else -> stringResource(R.string.island_noise_note)
            },
            subtitleLines = 2,
        ) { Gauge((db ?: 0) / 100f, color, db?.toString() ?: "--", "dB") }
    }
    val lunar = info.lunar
    if (lunar != null) {
        if (used != null || info.showDb || weather != null) Spacer(Modifier.height(14.dp))
        val month = LunarCalendar.monthWord(lunar.month).let {
            if (lunar.leap) stringResource(R.string.island_lunar_leap, it) else it
        }
        val sub = stringResource(
            R.string.island_lunar_sub,
            LunarCalendar.dayName(lunar.jd),
            LunarCalendar.monthName(lunar.month, lunar.year),
        )
        PanelRow(
            title = stringResource(R.string.island_lunar_title, lunar.day, month, LunarCalendar.yearName(lunar.year)),
            subtitle = LunarCalendar.festival(lunar)?.let { "$sub • $it" } ?: sub,
            subtitleLines = 2,
        ) { MoonPhase(lunar, style.content, Modifier.size(48.dp)) }
    }
}

@Composable
private fun MediaPanel(media: IslandContent.Media) {
    PanelRow(
        title = media.title,
        subtitle = media.artist,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ControlButton(Glyph.PREVIOUS) { MediaSource.previous() }
                ControlButton(if (media.playing) Glyph.PAUSE else Glyph.PLAY) { MediaSource.playPause() }
                ControlButton(Glyph.NEXT) { MediaSource.next() }
            }
        },
    ) { Art(media, 54.dp) }
    if (media.durationMs > 0) {
        Spacer(Modifier.height(6.dp))
        SeekBar(media)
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
        Modifier.size(42.dp).clip(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        GlyphIcon(glyph, Modifier.size(20.dp), LocalStyle.current.content)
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

private fun gigabytesPlain(bytes: Long): String = "%.1f".format(bytes / 1_073_741_824.0)

private fun noiseLabel(db: Int): Int = when {
    db < 40 -> R.string.noise_quiet
    db < 60 -> R.string.noise_normal
    db < 80 -> R.string.noise_loud
    else -> R.string.noise_very_loud
}

private fun formatTime(ms: Long): String {
    val total = ms / 1000
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
}
