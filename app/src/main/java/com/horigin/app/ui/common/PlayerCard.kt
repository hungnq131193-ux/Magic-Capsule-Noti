package com.horigin.app.ui.common

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.horigin.app.R
import com.horigin.app.capsule.CapsulePolicy

private val Soft = Color(0xFFB4BCC8)

/**
 * The expanded media island player: matches the native black Magic Capsule aesthetic with subtle
 * album-accent tinting and unobstructed, tactile icon-only transport controls.
 */
@Composable
fun PlayerCard(
    title: String,
    artist: String,
    cover: ImageBitmap?,
    logo: ImageBitmap?,
    accent: Color,
    playing: Boolean,
    positionMs: Long,
    durationMs: Long,
    canSeek: Boolean,
    onOpenApp: () -> Unit,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
    onSwipeClose: (() -> Unit)? = null,
) {
    val cardShape = RoundedCornerShape(36.dp)
    Box(
        modifier
            .fillMaxWidth()
            .clip(cardShape)
            .background(Color.Black)
            .background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.26f), accent.copy(alpha = 0.06f))))
            .border(1.dp, Color.White.copy(alpha = 0.14f), cardShape),
    ) {
        // Passive background hit absorber behind the Column (NOT an ancestor ClickableNode), so taps on empty
        // card surface do not close the backdrop while buttons and Slider receive 100% unobstructed gestures.
        Spacer(
            Modifier
                .matchParentSize()
                .pointerInput(onSwipeClose) {
                    if (onSwipeClose != null) {
                        detectVerticalDragGestures { _, dy -> if (dy < -14f) onSwipeClose() }
                    } else {
                        awaitEachGesture {
                            awaitFirstDown().consume()
                        }
                    }
                },
        )

        Column(
            Modifier
                .fillMaxWidth()
                .padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = if (onSwipeClose != null) 12.dp else 18.dp),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .clickable(onClickLabel = stringResource(R.string.player_open_app), onClick = onOpenApp)
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Cover(cover, logo, accent, 66.dp)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        title,
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        artist,
                        color = Soft,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(10.dp))
                Waves(playing, accent, 22.dp)
            }
            if (durationMs > 0L) {
                Spacer(Modifier.height(10.dp))
                SeekRow(positionMs, durationMs, canSeek, onSeek)
            } else {
                Spacer(Modifier.height(14.dp))
            }
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Spacer(Modifier.size(46.dp))
                Row(
                    horizontalArrangement = Arrangement.spacedBy(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TransportIconButton(
                        icon = R.drawable.ic_media_prev,
                        label = R.string.capsule_media_prev,
                        buttonSize = 54.dp,
                        iconSize = 28.dp,
                        primary = false,
                        accent = accent,
                        onClick = onPrevious,
                    )
                    TransportIconButton(
                        icon = if (playing) R.drawable.ic_media_pause else R.drawable.ic_media_play,
                        label = if (playing) R.string.capsule_media_pause else R.string.capsule_media_play,
                        buttonSize = 62.dp,
                        iconSize = 30.dp,
                        primary = true,
                        accent = accent,
                        onClick = onPlayPause,
                    )
                    TransportIconButton(
                        icon = R.drawable.ic_media_next,
                        label = R.string.capsule_media_next,
                        buttonSize = 54.dp,
                        iconSize = 28.dp,
                        primary = false,
                        accent = accent,
                        onClick = onNext,
                    )
                }
                TransportIconButton(
                    icon = R.drawable.ic_media_open,
                    label = R.string.player_open_app,
                    buttonSize = 46.dp,
                    iconSize = 21.dp,
                    primary = false,
                    accent = accent,
                    tint = Soft,
                    onClick = onOpenApp,
                )
            }
            if (onSwipeClose != null) {
                Spacer(Modifier.height(10.dp))
                Box(
                    Modifier
                        .fillMaxWidth()
                        .height(12.dp)
                        .pointerInput(onSwipeClose) {
                            detectVerticalDragGestures { _, dy -> if (dy < -10f) onSwipeClose() }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier
                            .size(width = 36.dp, height = 4.dp)
                            .background(Color.White.copy(alpha = 0.24f), CircleShape),
                    )
                }
            }
        }
    }
}

/** Enlarged, crisp album picture with a larger corner app-logo badge + hairline ring. */
@Composable
fun Cover(cover: ImageBitmap?, logo: ImageBitmap?, accent: Color, size: Dp) {
    Box(Modifier.size(size)) {
        val shape = RoundedCornerShape(size * 0.25f)
        val picture = cover ?: logo
        if (picture != null) {
            Image(
                picture,
                null,
                Modifier
                    .size(size)
                    .clip(shape)
                    .border(0.8.dp, Color.White.copy(alpha = 0.24f), shape),
                contentScale = ContentScale.Crop,
            )
        } else {
            Box(
                Modifier
                    .size(size)
                    .clip(shape)
                    .background(Brush.linearGradient(listOf(accent, Color(0xFF7A5CFF))))
                    .border(0.8.dp, Color.White.copy(alpha = 0.26f), shape),
            )
        }
        if (cover != null && logo != null) {
            Image(
                logo,
                null,
                Modifier
                    .align(Alignment.BottomEnd)
                    .size(size * 0.38f)
                    .clip(CircleShape)
                    .border(1.2.dp, Color.Black.copy(alpha = 0.55f), CircleShape),
                contentScale = ContentScale.Crop,
            )
        }
    }
}

/** Sound bars; consumes zero animation frames while paused. */
@Composable
fun Waves(playing: Boolean, color: Color, height: Dp) {
    Row(
        Modifier.height(height),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (playing) {
            val move = rememberInfiniteTransition(label = "waves")
            for ((i, ms) in listOf(420, 560, 380, 500).withIndex()) {
                val scale by move.animateFloat(
                    0.28f,
                    1f,
                    infiniteRepeatable(tween(ms, delayMillis = i * 60, easing = LinearEasing), RepeatMode.Reverse),
                    label = "bar$i",
                )
                Box(
                    Modifier
                        .width(3.dp)
                        .fillMaxHeight()
                        .graphicsLayer { scaleY = scale }
                        .background(color, CircleShape),
                )
            }
        } else {
            repeat(4) {
                Box(
                    Modifier
                        .width(3.dp)
                        .fillMaxHeight(0.24f)
                        .background(color.copy(alpha = 0.72f), CircleShape),
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SeekRow(
    positionMs: Long,
    durationMs: Long,
    canSeek: Boolean,
    onSeek: (Long) -> Unit,
) {
    var dragged by remember { mutableStateOf<Float?>(null) }
    val fraction = dragged ?: (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)
    val label = stringResource(R.string.player_seek)
    Slider(
        value = fraction,
        onValueChange = { dragged = it },
        onValueChangeFinished = {
            dragged?.let { onSeek((it * durationMs).toLong()) }
            dragged = null
        },
        enabled = canSeek,
        modifier = Modifier.fillMaxWidth().height(32.dp).semantics { contentDescription = label },
        thumb = {
            Box(Modifier.size(14.dp).background(if (canSeek) Color.White else Color.Transparent, CircleShape))
        },
        track = { state ->
            Box(Modifier.fillMaxWidth().height(4.dp).background(Color.White.copy(alpha = 0.24f), CircleShape)) {
                Box(Modifier.fillMaxWidth(state.value.coerceIn(0f, 1f)).height(4.dp).background(Color.White, CircleShape))
            }
        },
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(CapsulePolicy.clockText((fraction * durationMs).toLong()), color = Soft, fontSize = 12.sp)
        Text(CapsulePolicy.clockText(durationMs), color = Soft, fontSize = 12.sp)
    }
}

@Composable
private fun TransportIconButton(
    icon: Int,
    label: Int,
    buttonSize: Dp,
    iconSize: Dp,
    primary: Boolean,
    accent: Color,
    tint: Color = Color.White,
    onClick: () -> Unit,
) {
    val bgMod = if (primary) {
        Modifier
            .background(accent.copy(alpha = 0.28f), CircleShape)
            .border(1.dp, Color.White.copy(alpha = 0.20f), CircleShape)
    } else {
        Modifier
    }
    Box(
        Modifier
            .size(buttonSize)
            .clip(CircleShape)
            .then(bgMod)
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), stringResource(label), Modifier.size(iconSize), tint = tint)
    }
}
