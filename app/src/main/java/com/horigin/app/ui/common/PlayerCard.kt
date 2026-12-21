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
private val SoftGlass = Color(0xDFEEF3FC)

/**
 * The expanded media island player: supports classic opaque Black (`glass = false`) or
 * Lịch âm Widget's optical Liquid Glass (`glass = true`), with icon-only player transport controls.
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
    glass: Boolean,
    onOpenApp: () -> Unit,
    onPrevious: () -> Unit,
    onPlayPause: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    val subColor = if (glass) SoftGlass else Soft
    Column(
        modifier
            .fillMaxWidth()
            .islandSurface(glass = glass, cornerRadius = 36.dp, accent = accent, strong = true)
            .padding(horizontal = 20.dp, vertical = 18.dp),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .clickable(onClickLabel = stringResource(R.string.player_open_app), onClick = onOpenApp),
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
                    color = subColor,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(10.dp))
            Waves(playing, if (glass) Color.White else accent, 22.dp)
        }
        if (durationMs > 0L) {
            Spacer(Modifier.height(10.dp))
            SeekRow(positionMs, durationMs, canSeek, subColor, onSeek)
        } else {
            Spacer(Modifier.height(14.dp))
        }
        Spacer(Modifier.height(4.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Balanced invisible spacer on the left so Prev / Play / Next stay dead-center while Open App sits on the right.
            Spacer(Modifier.size(42.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TransportIconButton(
                    icon = R.drawable.ic_media_prev,
                    label = R.string.capsule_media_prev,
                    buttonSize = 50.dp,
                    iconSize = 28.dp,
                    primary = false,
                    glass = glass,
                    accent = accent,
                    onClick = onPrevious,
                )
                TransportIconButton(
                    icon = if (playing) R.drawable.ic_media_pause else R.drawable.ic_media_play,
                    label = if (playing) R.string.capsule_media_pause else R.string.capsule_media_play,
                    buttonSize = 58.dp,
                    iconSize = 30.dp,
                    primary = true,
                    glass = glass,
                    accent = accent,
                    onClick = onPlayPause,
                )
                TransportIconButton(
                    icon = R.drawable.ic_media_next,
                    label = R.string.capsule_media_next,
                    buttonSize = 50.dp,
                    iconSize = 28.dp,
                    primary = false,
                    glass = glass,
                    accent = accent,
                    onClick = onNext,
                )
            }
            TransportIconButton(
                icon = R.drawable.ic_media_open,
                label = R.string.player_open_app,
                buttonSize = 42.dp,
                iconSize = 20.dp,
                primary = false,
                glass = glass,
                accent = accent,
                tint = subColor,
                onClick = onOpenApp,
            )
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
    subColor: Color,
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
        modifier = Modifier.fillMaxWidth().height(28.dp).semantics { contentDescription = label },
        thumb = {
            Box(Modifier.size(13.dp).background(if (canSeek) Color.White else Color.Transparent, CircleShape))
        },
        track = { state ->
            Box(Modifier.fillMaxWidth().height(4.dp).background(Color.White.copy(alpha = 0.24f), CircleShape)) {
                Box(Modifier.fillMaxWidth(state.value.coerceIn(0f, 1f)).height(4.dp).background(Color.White, CircleShape))
            }
        },
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(CapsulePolicy.clockText((fraction * durationMs).toLong()), color = subColor, fontSize = 12.sp)
        Text(CapsulePolicy.clockText(durationMs), color = subColor, fontSize = 12.sp)
    }
}

@Composable
private fun TransportIconButton(
    icon: Int,
    label: Int,
    buttonSize: Dp,
    iconSize: Dp,
    primary: Boolean,
    glass: Boolean,
    accent: Color,
    tint: Color = Color.White,
    onClick: () -> Unit,
) {
    val bgMod = when {
        primary && glass -> Modifier
            .background(Color.White.copy(alpha = 0.20f), CircleShape)
            .border(1.dp, Color.White.copy(alpha = 0.42f), CircleShape)
        primary -> Modifier
            .background(accent.copy(alpha = 0.26f), CircleShape)
            .border(1.dp, Color.White.copy(alpha = 0.18f), CircleShape)
        else -> Modifier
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
