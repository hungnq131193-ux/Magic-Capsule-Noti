package com.horigin.app.overlay

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.horigin.app.capsule.CapsulePolicy
import com.horigin.app.ui.common.islandSurface
import kotlinx.coroutines.delay
import kotlin.math.abs

/** Keeps white text readable on clear glass above a bright wallpaper. */
private val OnGlass = TextStyle(
    color = Color.White,
    fontSize = 13.sp,
    fontWeight = FontWeight.SemiBold,
    shadow = Shadow(Color.Black.copy(alpha = 0.55f), Offset(0f, 1f), 5f),
)

/** One row: picture and name left of the camera, live part right of it. Fills the island window. */
@Composable
fun GlassIslandContent(
    model: IslandModel?,
    visible: Boolean,
    gapPx: Int,
    onTap: () -> Unit,
    onDismiss: () -> Unit,
) {
    val m = model ?: return
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val shown by animateFloatAsState(
        if (visible && entered) 1f else 0f,
        if (visible) spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow) else tween(180),
        label = "island",
    )
    val accent = Color(m.accent)
    val base = LocalDensity.current
    // The status bar does not grow with the phone's font size, so the island must not either.
    CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 1f)) {
        val gap = with(LocalDensity.current) { gapPx.toDp() }
        Row(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = 0.4f + 0.6f * shown
                    scaleY = 0.7f + 0.3f * shown
                    alpha = (shown * 1.6f).coerceIn(0f, 1f)
                    transformOrigin = TransformOrigin(0.5f, 0.5f)
                }
                .islandSurface(glass = true, cornerRadius = 40.dp, accent = accent, strong = false, tilt = false)
                .semantics { contentDescription = "${m.app}: ${m.title}" }
                .pointerInput(m.key) {
                    var total = Offset.Zero
                    detectDragGestures(
                        onDragStart = { total = Offset.Zero },
                        onDragEnd = {
                            val limit = 18.dp.toPx()
                            if (total.y < -limit || abs(total.x) > limit * 2) onDismiss()
                        },
                    ) { _, by -> total += by }
                }
                .clickable(remember { MutableInteractionSource() }, indication = null, onClick = onTap)
                .padding(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(Modifier.weight(1f).fillMaxHeight(), verticalAlignment = Alignment.CenterVertically) {
                Image(
                    remember(m.art) { m.art.asImageBitmap() },
                    null,
                    Modifier.fillMaxHeight().aspectRatio(1f).clip(CircleShape),
                    contentScale = ContentScale.Crop,
                )
                Spacer(Modifier.width(6.dp))
                Text(m.title, style = OnGlass, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(gap))
            Box(Modifier.weight(1f).padding(end = 8.dp), contentAlignment = Alignment.CenterEnd) {
                val tint = brighten(accent)
                when {
                    m.isMedia -> Bars(m.playing, tint)
                    m.chronoBaseMs != null -> Clock(m.chronoBaseMs, m.countDown, tint)
                    m.progress != null ->
                        Text(if (m.progress < 0f) "…" else "${(m.progress * 100).toInt()}%", style = OnGlass.copy(color = tint))
                    else -> {
                        // The first subtitle piece is the name, which is already on the left.
                        val line = if (m.line.startsWith(m.title)) m.text.ifBlank { m.app } else m.line
                        Text(
                            line,
                            Modifier.basicMarquee(iterations = 2, initialDelayMillis = 900),
                            style = OnGlass.copy(fontWeight = FontWeight.Medium),
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

/** App colours can be dark; on glass the live part needs a light version of them. */
private fun brighten(c: Color): Color = Color(
    red = 0.45f + c.red * 0.55f,
    green = 0.45f + c.green * 0.55f,
    blue = 0.45f + c.blue * 0.55f,
)

/** Sound bars that move in 3 steps a second, so a long song does not redraw the screen at 120 Hz. */
@Composable
private fun Bars(playing: Boolean, color: Color) {
    var step by remember { mutableIntStateOf(0) }
    LaunchedEffect(playing) {
        while (playing) {
            delay(330)
            step++
        }
    }
    Row(Modifier.height(16.dp), Arrangement.spacedBy(2.5.dp), Alignment.CenterVertically) {
        repeat(4) { i ->
            Box(
                Modifier
                    .width(3.dp)
                    .fillMaxHeight(if (playing) BAR_HEIGHTS[(step * (i + 1) + i * 2) % BAR_HEIGHTS.size] else 0.25f)
                    .background(color, CircleShape),
            )
        }
    }
}

private val BAR_HEIGHTS = floatArrayOf(0.35f, 0.8f, 0.55f, 1f, 0.45f, 0.7f, 0.9f)

@Composable
private fun Clock(baseMs: Long, countDown: Boolean, color: Color) {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(baseMs) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    val ms = (if (countDown) baseMs - now else now - baseMs).coerceAtLeast(0L)
    Text(CapsulePolicy.clockText(ms), style = OnGlass.copy(color = color), maxLines = 1)
}
