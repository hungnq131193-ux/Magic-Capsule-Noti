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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.horigin.app.R
import com.horigin.app.ui.common.Cover
import com.horigin.app.ui.common.PlayerCard
import com.horigin.app.ui.common.SectionCard
import com.horigin.app.ui.common.Segments
import com.horigin.app.ui.common.Waves
import kotlinx.coroutines.delay

private const val DEMO_LENGTH_MS = 214_000L
private val DemoAccent = Color(0xFFFF8A4C)

/** A small phone top that shows the two behaviours: messages stay a capsule, sound opens a player. */
@Composable
fun CapsuleDemo() {
    var kind by rememberSaveable { mutableIntStateOf(0) }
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
                .clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp, bottomStart = 14.dp, bottomEnd = 14.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF1B3B6F), Color(0xFF5B3E8E), Color(0xFFB4576B))))
                .clickable(enabled = open) { open = false }
                .animateContentSize()
                .heightIn(min = 104.dp)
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
            Modifier.fillMaxWidth().padding(vertical = 12.dp),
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
            .width(236.dp)
            .clip(CircleShape)
            .background(Color.Black)
            .clickable(onClick = onTap)
            .padding(horizontal = 7.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (kind == 1) {
            Cover(null, null, DemoAccent, 24.dp)
        } else {
            Box(Modifier.size(24.dp).background(Color(0xFF2F80ED), CircleShape), contentAlignment = Alignment.Center) {
                Text("M", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
        }
        Text(
            stringResource(if (kind == 1) R.string.demo_song else R.string.capsule_test_title),
            Modifier.weight(1f),
            color = Color.White,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        // The camera.
        Box(Modifier.size(15.dp).background(Color(0xFF14161A), CircleShape).border(1.dp, Color(0xFF2A2E35), CircleShape))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            if (kind == 1) {
                Waves(playing, DemoAccent, 16.dp)
            } else {
                Text(stringResource(R.string.demo_message_text), color = Color(0xFFB9C0CC), fontSize = 12.sp, maxLines = 1)
            }
        }
        Spacer(Modifier.width(2.dp))
    }
}
