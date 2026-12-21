package com.horigin.app.ui.home

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.horigin.app.R
import com.horigin.app.capsule.CapsuleLook
import com.horigin.app.capsule.CapsulePolicy
import com.horigin.app.ui.common.SectionCard
import com.horigin.app.ui.common.Segments
import kotlinx.coroutines.delay

/** Interactive top-of-phone preview matching the real native status-bar Magic Capsule (Messages & Live Activities). */
@Composable
fun CapsuleDemo() {
    var kind by rememberSaveable { mutableIntStateOf(0) }
    val title = stringResource(R.string.capsule_test_title)
    val body = stringResource(R.string.capsule_test_text)
    val frames = remember(title, body) { CapsuleLook.messageFrames(title, body, person = true) }
    var frameIdx by remember { mutableIntStateOf(0) }
    var callSec by remember { mutableLongStateOf(42_000L) }

    LaunchedEffect(kind, frames) {
        frameIdx = 0
        while (kind == 0 && frames.size > 1) {
            val line = frames.getOrElse(frameIdx) { title }
            delay(CapsuleLook.chipFrameMs(line, frameIdx, frames.size))
            frameIdx = (frameIdx + 1) % frames.size
        }
    }
    LaunchedEffect(kind) {
        while (kind == 1) {
            delay(1_000)
            callSec += 1_000L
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
                .heightIn(min = 104.dp)
                .padding(14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            val rightText = when (kind) {
                0 -> frames.getOrElse(frameIdx) { title }
                1 -> CapsulePolicy.clockText(callSec)
                else -> "64%"
            }
            val haloFraction = if (kind == 0 && frames.isNotEmpty()) {
                val left = (frames.size - frameIdx).toLong()
                CapsuleLook.haloFraction(left, frames.size.toLong())
            } else {
                1f
            }
            AnimatedContent(kind, label = "demo_pill") { k ->
                DemoPill(k, rightText, haloFraction)
            }
        }
        Text(
            stringResource(if (kind == 0) R.string.demo_message_hint else R.string.demo_live_hint),
            Modifier.fillMaxWidth().padding(vertical = 10.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Segments(
            listOf(
                stringResource(R.string.look_try_message),
                stringResource(R.string.look_try_call),
                stringResource(R.string.look_try_progress),
            ),
            kind,
        ) { kind = it }
    }
}

@Composable
private fun DemoPill(kind: Int, rightText: String, haloFraction: Float = 1f) {
    Row(
        Modifier
            .width(214.dp)
            .clip(CircleShape)
            .background(Color.Black)
            .border(0.8.dp, Color.White.copy(alpha = 0.14f), CircleShape)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            when (kind) {
                0 -> Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.size(24.dp)) {
                        val stroke = 2.2.dp.toPx()
                        drawArc(Color(0x3D4DA3FF), 0f, 360f, false, style = Stroke(stroke))
                        drawArc(
                            Color(0xFF4DA3FF),
                            -90f,
                            360f * haloFraction.coerceIn(0.08f, 1f),
                            false,
                            style = Stroke(stroke, cap = StrokeCap.Round),
                        )
                    }
                    Box(
                        Modifier
                            .size(18.dp)
                            .background(Brush.linearGradient(listOf(Color(0xFF4296FF), Color(0xFF1F6FEB))), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_kind_message),
                            contentDescription = null,
                            modifier = Modifier.size(11.dp),
                            tint = Color.White,
                        )
                    }
                }
                1 -> Box(
                    Modifier
                        .size(24.dp)
                        .background(Color(0xFF22B573), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painterResource(R.drawable.ic_kind_live),
                        contentDescription = null,
                        modifier = Modifier.size(14.dp),
                        tint = Color.White,
                    )
                }
                else -> Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.size(24.dp)) {
                        val stroke = 2.4.dp.toPx()
                        drawArc(Color(0x4A4296FF), 0f, 360f, false, style = Stroke(stroke))
                        drawArc(Color(0xFF4296FF), -90f, 230f, false, style = Stroke(stroke, cap = StrokeCap.Round))
                    }
                    Icon(
                        painterResource(R.drawable.ic_kind_live),
                        contentDescription = null,
                        modifier = Modifier.size(12.dp),
                        tint = Color(0xFF8CC4FF),
                    )
                }
            }
        }
        // Front camera punch-hole lens in the center of the native Magic Capsule.
        Box(
            Modifier
                .size(14.dp)
                .background(Color(0xFF0C0E12), CircleShape)
                .border(1.dp, Color.White.copy(alpha = 0.14f), CircleShape),
        )
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterEnd) {
            Text(
                rightText,
                color = Color.White,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.width(2.dp))
    }
}
