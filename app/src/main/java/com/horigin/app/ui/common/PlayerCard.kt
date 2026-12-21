package com.horigin.app.ui.common

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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

private val Soft = Color(0xFF9AA0AB)

/** The opened music capsule: black like the camera area it grows out of. */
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
) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(36.dp))
            .background(Color.Black)
            .background(Brush.verticalGradient(listOf(accent.copy(alpha = 0.26f), accent.copy(alpha = 0.06f))))
            .padding(horizontal = 20.dp, vertical = 18.dp),
    ) {
        Row(
            Modifier.fillMaxWidth().clickable(onClickLabel = stringResource(R.string.player_open_app), onClick = onOpenApp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Cover(cover, logo, accent, 60.dp)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = Color.White, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(3.dp))
                Text(artist, color = Soft, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(12.dp))
            Waves(playing, accent, 22.dp)
        }
        if (durationMs > 0L) {
            Spacer(Modifier.height(8.dp))
            SeekRow(positionMs, durationMs, canSeek, onSeek)
        } else {
            Spacer(Modifier.height(14.dp))
        }
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(28.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RoundButton(R.drawable.ic_media_prev, R.string.capsule_media_prev, 34.dp, onPrevious)
            RoundButton(
                if (playing) R.drawable.ic_media_pause else R.drawable.ic_media_play,
                if (playing) R.string.capsule_media_pause else R.string.capsule_media_play,
                44.dp,
                onPlayPause,
            )
            RoundButton(R.drawable.ic_media_next, R.string.capsule_media_next, 34.dp, onNext)
        }
    }
}

/** Song picture with the app logo in its corner; a coloured note-free tile when there is none. */
@Composable
fun Cover(cover: ImageBitmap?, logo: ImageBitmap?, accent: Color, size: Dp) {
    Box(Modifier.size(size)) {
        val shape = RoundedCornerShape(size * 0.24f)
        val picture = cover ?: logo
        if (picture != null) {
            Image(picture, null, Modifier.size(size).clip(shape), contentScale = ContentScale.Crop)
        } else {
            Box(Modifier.size(size).clip(shape).background(Brush.linearGradient(listOf(accent, Color(0xFF7A5CFF)))))
        }
        if (cover != null && logo != null) {
            Image(logo, null, Modifier.align(Alignment.BottomEnd).size(size * 0.34f).clip(CircleShape))
        }
    }
}

/** Sound bars; they stand still while paused. */
@Composable
fun Waves(playing: Boolean, color: Color, height: Dp) {
    val move = rememberInfiniteTransition(label = "waves")
    Row(Modifier.height(height), horizontalArrangement = Arrangement.spacedBy(3.dp), verticalAlignment = Alignment.CenterVertically) {
        for ((i, ms) in listOf(420, 560, 380, 500).withIndex()) {
            val scale by move.animateFloat(
                0.3f,
                1f,
                infiniteRepeatable(tween(ms, delayMillis = i * 60, easing = LinearEasing), RepeatMode.Reverse),
                label = "bar$i",
            )
            Box(
                Modifier
                    .width(3.dp)
                    .fillMaxHeight()
                    .graphicsLayer { scaleY = if (playing) scale else 0.22f }
                    .background(color, CircleShape),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SeekRow(positionMs: Long, durationMs: Long, canSeek: Boolean, onSeek: (Long) -> Unit) {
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
            Box(Modifier.size(12.dp).background(if (canSeek) Color.White else Color.Transparent, CircleShape))
        },
        track = { state ->
            Box(Modifier.fillMaxWidth().height(4.dp).background(Color.White.copy(alpha = 0.2f), CircleShape)) {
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
private fun RoundButton(icon: Int, label: Int, size: Dp, onClick: () -> Unit) {
    Box(
        Modifier.size(60.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(icon), stringResource(label), Modifier.size(size), tint = Color.White)
    }
}
