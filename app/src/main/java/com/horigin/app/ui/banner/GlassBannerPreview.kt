package com.horigin.app.ui.banner

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.horigin.app.R
import com.horigin.app.core.SettingsData
import com.horigin.app.overlay.DropContrast
import com.horigin.app.ui.common.LocalDarkUi
import com.horigin.app.ui.common.SectionCard

/** Still picture of the glass card with the chosen glass and ink. */
@Composable
internal fun GlassBannerPreview(settings: SettingsData) {
    val darkUi = LocalDarkUi.current
    val lightInk = DropContrast.useLightInk(
        glassLevel = settings.dropGlass,
        inkMode = settings.dropInkMode,
        nightMode = darkUi,
        wallpaperDark = darkUi,
    )
    val liquid = settings.dropGlass == 0
    val cardBrush = when (settings.dropGlass) {
        0 -> if (lightInk) {
            Brush.linearGradient(listOf(Color(0x52343C52), Color(0x361B202E), Color(0x4A2E384E)))
        } else {
            Brush.linearGradient(listOf(Color(0x66FFFFFF), Color(0x3BE8F2FF), Color(0x5CF6FAFF)))
        }
        1 -> if (lightInk) {
            Brush.verticalGradient(listOf(Color(0x8E1E222D), Color(0x88151821)))
        } else {
            Brush.verticalGradient(listOf(Color(0x94F7F3FD), Color(0x88EFE9F8)))
        }
        else -> Brush.verticalGradient(listOf(Color(0xE0F9F8FD), Color(0xD8F2EFF9)))
    }
    val rimWidth = if (liquid) 0.55.dp else 1.2.dp
    val rimColor = if (liquid) Color.White.copy(alpha = 0.42f) else Color.White.copy(alpha = 0.68f)
    val ink = if (lightInk) Color.White else Color(0xFF141720)
    val subInk = if (lightInk) Color(0xFFE7ECF5) else Color(0xFF282D3B)

    SectionCard {
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(
                    Brush.linearGradient(
                        if (darkUi) {
                            listOf(Color(0xFF10254A), Color(0xFF392363), Color(0xFF8C3957))
                        } else {
                            listOf(Color(0xFF9AC5FF), Color(0xFFCBB8FF), Color(0xFFFFC8B8))
                        },
                    ),
                )
                .padding(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    Modifier
                        .size(12.dp)
                        .background(Color(0xFF0B0D12), CircleShape)
                        .border(0.8.dp, Color.White.copy(alpha = 0.22f), CircleShape),
                )
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(22.dp))
                        .background(cardBrush)
                        .border(rimWidth, rimColor, RoundedCornerShape(22.dp))
                        .padding(horizontal = 13.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .size(36.dp)
                            .background(Brush.linearGradient(listOf(Color(0xFF4296FF), Color(0xFF1F6FEB))), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            painterResource(R.drawable.ic_kind_message),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = Color.White,
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                stringResource(R.string.capsule_test_title),
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold,
                                color = ink,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "${stringResource(R.string.drop_now)} ◐",
                                fontSize = 11.sp,
                                color = subInk,
                            )
                        }
                        Text(
                            stringResource(R.string.capsule_test_text),
                            fontSize = 12.5.sp,
                            color = subInk,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
