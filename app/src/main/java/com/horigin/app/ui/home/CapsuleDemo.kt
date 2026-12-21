package com.horigin.app.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.basicMarquee
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.horigin.app.R
import com.horigin.app.ui.common.PlayerCard
import com.horigin.app.ui.common.SectionCard
import com.horigin.app.ui.common.Segments
import com.horigin.app.ui.common.Waves
import kotlinx.coroutines.delay

private const val DEMO_LENGTH_MS = 214_000L
private val DemoAccent = Color(0xFFFF8A4C)

/** Interactive top-of-phone preview matching the real on-screen black Magic Capsule 1:1. */
@Composable
fun CapsuleDemo() {
    var kind by rememberSaveable { mutableIntStateOf(1) }
    var open by rememberSaveable { mutableStateOf(false) }
    var playing by rememberSaveable { mutableStateOf(true) }
    var position by rememberSaveable { mutableLongStateOf(72_000L) }
    LaunchedEffect(playing, open) {
        while (playing && open) {
            delay(1_000)
            position = (position + 1_000) % DEMO_LENGTH_MS
        }
    }
    SectionCard {
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp, bottomStart = 16.dp, bottomEnd = 16.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF14356B), Color(0xFF53348D), Color(0xFFC25474))))
                .drawBehind {
                    drawCircle(
                        Brush.radialGradient(
                            listOf(Color(0x6648D1FF), Color.Transparent),
                            Offset(size.width * 0.22f, size.height * 0.30f),
                            size.width * 0.52f,
                        ),
                        radius = size.width * 0.52f,
                        center = Offset(size.width * 0.22f, size.height * 0.30f),
                    )
                    drawCircle(
                        Brush.radialGradient(
                            listOf(Color(0x59FFB36B), Color.Transparent),
                            Offset(size.width * 0.80f, size.height * 0.72f),
                            size.width * 0.46f,
                        ),
                        radius = size.width * 0.46f,
                        center = Offset(size.width * 0.80f, size.height * 0.72f),
                    )
                }
                .clickable(enabled = open) { open = false }
                .animateContentSize()
                .heightIn(min = 108.dp)
                .padding(10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (kind == 1 && open) {
                PlayerCard(
                    title = stringResource(R.string.demo_song),
                    artist = stringResource(R.string.demo_artist),
                    cover = null,
                    logo = null,
                    accent = DemoAccent,
                    playing = playing,
                    positionMs = position,
                    durationMs = DEMO_LENGTH_MS,
                    canSeek = true,
                    onOpenApp = { open = false },
                    onPrevious = { position = 0L },
                    onPlayPause = { playing = !playing },
                    onNext = { position = 0L },
                    onSeek = { position = it },
                )
            } else {
                AnimatedContent(kind, label = "pill") { DemoPill(it, playing) { if (it == 1) open = true } }
            }
        }
        Text(
            stringResource(
                when {
                    kind == 0 -> R.string.demo_message_hint
                    open -> R.string.demo_audio_open_hint
                    else -> R.string.demo_audio_hint
                },
            ),
            Modifier.fillMaxWidth().padding(vertical = 10.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Segments(listOf(stringResource(R.string.demo_message), stringResource(R.string.demo_audio)), kind) {
            kind = it
            open = false
        }
    }
}

@Composable
private fun DemoPill(kind: Int, playing: Boolean, onTap: () -> Unit) {
    Row(
        Modifier
            .width(if (kind == 1) 236.dp else 258.dp)
            .clip(CircleShape)
            .background(Color.Black)
            .border(0.8.dp, Color.White.copy(alpha = 0.14f), CircleShape)
            .clickable(onClick = onTap)
            .padding(start = 6.dp, top = 5.dp, bottom = 5.dp, end = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (kind == 1) {
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                DemoAlbumWithAppBadge()
            }
            CameraDot()
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Waves(playing, DemoAccent, 14.dp)
                    Text(
                        stringResource(R.string.demo_song),
                        Modifier
                            .weight(1f, fill = false)
                            .basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 800, velocity = 34.dp),
                        color = Color.White,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                    )
                }
            }
        } else {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(30.dp)
                        .background(Brush.linearGradient(listOf(Color(0xFF4296FF), Color(0xFF1F6FEB))), CircleShape)
                        .border(0.8.dp, Color.White.copy(alpha = 0.28f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_kind_message),
                        contentDescription = null,
                        modifier = Modifier.size(17.dp),
                        tint = Color.White,
                    )
                }
                Spacer(Modifier.width(6.dp))
                Text(
                    stringResource(R.string.capsule_test_title),
                    color = Color.White,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            CameraDot()
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                Text(
                    stringResource(R.string.capsule_test_text),
                    Modifier
                        .fillMaxWidth()
                        .basicMarquee(iterations = Int.MAX_VALUE, initialDelayMillis = 300, velocity = 42.dp),
                    color = Color(0xFFE6ECF5),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun CameraDot() {
    Box(
        Modifier
            .size(15.dp)
            .background(Color(0xFF0C0E12), CircleShape)
            .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape),
    )
}

/** Album cover circle + bottom-right app icon badge, matching `CapsuleArt.avatarWithBadge` 1:1. */
@Composable
private fun DemoAlbumWithAppBadge() {
    Box(Modifier.size(31.dp)) {
        Box(
            Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(DemoAccent, Color(0xFF7A5CFF))))
                .border(0.8.dp, Color.White.copy(alpha = 0.25f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier
                    .size(9.dp)
                    .background(Color.Black.copy(alpha = 0.36f), CircleShape)
                    .border(0.8.dp, Color.White.copy(alpha = 0.32f), CircleShape),
            )
        }
        Box(
            Modifier
                .align(Alignment.BottomEnd)
                .size(14.dp)
                .background(Color(0xFFFF3B30), CircleShape)
                .border(1.3.dp, Color.Black, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painterResource(R.drawable.ic_kind_audio),
                contentDescription = null,
                modifier = Modifier.size(8.dp),
                tint = Color.White,
            )
        }
    }
}
