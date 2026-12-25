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
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import com.horigin.app.ui.common.Glass
import com.horigin.app.ui.common.GlassLook
import com.horigin.app.ui.common.LocalDarkUi
import com.horigin.app.ui.common.SectionCard
import com.horigin.app.ui.common.glass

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
    val smoke = if (lightInk) Color(0xFF151A21) else Color.White
    val card = when (settings.dropGlass) {
        0 -> GlassLook(smoke.copy(alpha = 0.34f), haze = 0.4f)
        1 -> GlassLook(smoke.copy(alpha = 0.56f), haze = 1f)
        else -> GlassLook(Color(0xFFF6F4FB).copy(alpha = 0.86f), haze = 1f)
    }
    val ink = if (lightInk) Color.White else Color(0xFF141720)
    val subInk = if (lightInk) Color(0xFFE7ECF5) else Color(0xFF282D3B)

    SectionCard {
        Box(
            Modifier
                .fillMaxWidth()
                .glass(Glass.clear, 20.dp)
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
                        .glass(card, 22.dp)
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
