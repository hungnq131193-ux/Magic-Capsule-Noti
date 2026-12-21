package com.horigin.app.overlay

import android.os.SystemClock
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.fillMaxWidth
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
import com.horigin.app.capsule.CapsuleLook
import com.horigin.app.capsule.CapsulePolicy
import kotlin.math.abs
import kotlinx.coroutines.delay

private val PillText = TextStyle(
    color = Color.White,
    fontSize = 12.sp,
    fontWeight = FontWeight.SemiBold,
)

/**
 * Pure solid-black Magic Capsule centered on the camera punch-hole — matches the in-app demo 1:1:
 * - Media: `[Circular Album Art + App Badge]  ⚫  [Colored Sound Waves + Song Title]` (1 tap opens PlayerCard).
 * - Notification: `[Sender/App Icon + Short Name]  ⚫  [Smooth Horizontal Scrolling Message Content]`.
 */
@Composable
fun BlackIslandContent(
    model: IslandModel?,
    visible: Boolean,
    gapPx: Int,
    onTap: () -> Unit,
    onDismiss: () -> Unit,
    onExpired: () -> Unit,
) {
    val m = model ?: return
    LaunchedEffect(m.key, m.expireAtElapsedMs) {
        val exp = m.expireAtElapsedMs ?: return@LaunchedEffect
        val wait = (exp - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        delay(wait)
        onExpired()
    }
    var entered by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { entered = true }
    val shown by animateFloatAsState(
        if (visible && entered) 1f else 0f,
        if (visible) spring(dampingRatio = 0.74f, stiffness = Spring.StiffnessMediumLow) else tween(180),
        label = "black_island",
    )
    val accent = Color(m.accent)
    val tint = brighten(accent)
    val art = remember(m.art) { m.art.asImageBitmap() }
    val base = LocalDensity.current

    CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 1f)) {
        val gap = with(LocalDensity.current) { gapPx.toDp() }
        Row(
            Modifier
                .fillMaxSize()
                .graphicsLayer {
                    scaleX = 0.42f + 0.58f * shown
                    scaleY = 0.72f + 0.28f * shown
                    alpha = (shown * 1.6f).coerceIn(0f, 1f)
                    transformOrigin = TransformOrigin(0.5f, 0.5f)
                }
                .clip(CircleShape)
                .background(Color.Black)
                .border(0.8.dp, Color.White.copy(alpha = 0.14f), CircleShape)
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
                .padding(start = 5.dp, top = 4.dp, bottom = 4.dp, end = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (m.isMedia) {
                // Media mode: matches Image 2 (CapsuleDemo) 1:1 — large circular album cover + app badge on left,
                // camera in center, colored animated sound-wave bars + song title on right.
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.CenterStart) {
                    Image(
                        art,
                        contentDescription = null,
                        modifier = Modifier
                            .fillMaxHeight()
                            .aspectRatio(1f)
                            .clip(CircleShape)
                            .border(0.7.dp, Color.White.copy(alpha = 0.22f), CircleShape),
                        contentScale = ContentScale.Crop,
                    )
                }
                Spacer(Modifier.width(gap))
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.CenterEnd) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Bars(m.playing, tint)
                        Text(
                            m.title,
                            Modifier
                                .weight(1f, fill = false)
                                .basicMarquee(
                                    iterations = Int.MAX_VALUE,
                                    initialDelayMillis = 900,
                                    repeatDelayMillis = 1_100,
                                    velocity = 34.dp,
                                ),
                            style = PillText.copy(fontSize = 11.5.sp, fontWeight = FontWeight.Medium),
                            maxLines = 1,
                        )
                    }
                }
            } else {
                // Notification / Live activity mode: enlarged icon + sender/app name left of camera,
                // horizontally scrolling message content (or live timer / progress %) right of camera.
                Row(
                    Modifier.weight(1f).fillMaxHeight(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Image(
                        art,
                        contentDescription = null,
                        modifier = Modifier
                            .fillMaxHeight()
                            .aspectRatio(1f)
                            .clip(CircleShape),
                        contentScale = ContentScale.Crop,
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        CapsuleLook.shortName(m.title.ifBlank { m.app }),
                        style = PillText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(gap))
                when {
                    m.chronoBaseMs != null -> Box(
                        Modifier.weight(1f).fillMaxHeight(),
                        contentAlignment = Alignment.CenterEnd,
                    ) {
                        Clock(m.chronoBaseMs, m.countDown, tint)
                    }
                    m.progress != null -> Box(
                        Modifier.weight(1f).fillMaxHeight(),
                        contentAlignment = Alignment.CenterEnd,
                    ) {
                        Text(
                            if (m.progress < 0f) "…" else "${(m.progress * 100).toInt()}%",
                            style = PillText.copy(color = tint),
                            maxLines = 1,
                        )
                    }
                    else -> Box(
                        Modifier.weight(1f).fillMaxHeight(),
                        contentAlignment = Alignment.CenterStart,
                    ) {
                        val scrollMod = if (m.scrollText) {
                            Modifier.basicMarquee(
                                iterations = Int.MAX_VALUE,
                                initialDelayMillis = 300,
                                repeatDelayMillis = 700,
                                velocity = 42.dp,
                            )
                        } else {
                            Modifier
                        }
                        Text(
                            m.marqueeText,
                            Modifier.fillMaxWidth().then(scrollMod),
                            style = PillText.copy(color = Color(0xFFE6ECF5), fontWeight = FontWeight.Medium),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

private fun brighten(c: Color): Color = Color(
    red = 0.35f + c.red * 0.65f,
    green = 0.35f + c.green * 0.65f,
    blue = 0.35f + c.blue * 0.65f,
)

/** Colored equalizer sound bars: 3 steps/s while playing (low battery), 0 frames when paused. */
@Composable
private fun Bars(playing: Boolean, color: Color) {
    var step by remember { mutableIntStateOf(0) }
    LaunchedEffect(playing) {
        while (playing) {
            delay(280)
            step++
        }
    }
    Row(Modifier.height(15.dp), Arrangement.spacedBy(2.5.dp), Alignment.CenterVertically) {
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

private val BAR_HEIGHTS = floatArrayOf(0.32f, 0.82f, 0.52f, 1f, 0.42f, 0.72f, 0.92f)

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
    Text(CapsulePolicy.clockText(ms), style = PillText.copy(color = color), maxLines = 1)
}
