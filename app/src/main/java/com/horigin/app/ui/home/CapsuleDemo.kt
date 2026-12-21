package com.horigin.app.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.horigin.app.R
import com.horigin.app.capsule.CapsuleMirror
import com.horigin.app.core.AppSettings
import com.horigin.app.ui.common.Cover
import com.horigin.app.ui.common.PlayerCard
import com.horigin.app.ui.common.SectionCard
import com.horigin.app.ui.common.Segments
import com.horigin.app.ui.common.Waves
import com.horigin.app.ui.common.islandSurface
import kotlinx.coroutines.delay

private const val DEMO_LENGTH_MS = 214_000L
private val DemoAccent = Color(0xFFFF8A4C)

/** Interactive top-of-phone preview demonstrating message capsule, media player & Black vs Liquid Glass style. */
@Composable
fun CapsuleDemo(glass: Boolean) {
    val appContext = LocalContext.current.applicationContext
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
                    glass = glass,
                    onOpenApp = { open = false },
                    onPrevious = { position = 0L },
                    onPlayPause = { playing = !playing },
                    onNext = { position = 0L },
                    onSeek = { position = it },
                )
            } else {
                AnimatedContent(kind, label = "pill") { DemoPill(it, playing, glass) { if (it == 1) open = true } }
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
        Spacer(Modifier.height(8.dp))
        Segments(
            listOf(stringResource(R.string.island_style_black), stringResource(R.string.island_style_glass)),
            if (glass) 1 else 0,
        ) { idx ->
            AppSettings.edit(onSaved = { CapsuleMirror.onLookChanged(appContext) }) { copy(islandGlass = idx == 1) }
        }
    }
}

@Composable
private fun DemoPill(kind: Int, playing: Boolean, glass: Boolean, onTap: () -> Unit) {
    val accent = if (kind == 1) DemoAccent else Color(0xFF2F80ED)
    Row(
        Modifier
            .width(248.dp)
            .islandSurface(glass = glass, cornerRadius = 26.dp, accent = accent, strong = false)
            .clickable(onClick = onTap)
            .padding(horizontal = 6.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (kind == 1) {
            Cover(null, null, DemoAccent, 30.dp)
        } else {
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
        }
        Text(
            stringResource(if (kind == 1) R.string.demo_song else R.string.capsule_test_title),
            Modifier.weight(1f),
            color = Color.White,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        // Front camera punch-hole lens.
        Box(
            Modifier
                .size(15.dp)
                .background(Color(0xFF0C0E12), CircleShape)
                .border(1.dp, Color.White.copy(alpha = if (glass) 0.22f else 0.14f), CircleShape),
        )
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            if (kind == 1) {
                Waves(playing, if (glass) Color.White else DemoAccent, 16.dp)
            } else {
                Text(
                    stringResource(R.string.demo_message_text),
                    color = if (glass) Color(0xEBFFFFFF) else Color(0xFFB9C0CC),
                    fontSize = 12.sp,
                    maxLines = 1,
                )
            }
        }
        Spacer(Modifier.width(4.dp))
    }
}
