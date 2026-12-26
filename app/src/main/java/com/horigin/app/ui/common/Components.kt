package com.horigin.app.ui.common

import androidx.compose.animation.core.Easing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun SectionCard(modifier: Modifier = Modifier, tint: Color? = null, content: @Composable () -> Unit) {
    val base = Glass.card(LocalDarkUi.current)
    val look = if (tint == null) base else base.copy(tint = tint.compositeOver(base.tint))
    Box(modifier.fillMaxWidth()) {
        // A sibling of the text, not its parent: while scrolling only the glass is drawn anew.
        Spacer(Modifier.matchParentSize().glass(look, 26.dp))
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)) { content() }
    }
}

/** Crisp section heading inside a card. */
@Composable
fun CardTitle(text: String, trailing: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().padding(bottom = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
        )
        if (trailing != null) trailing()
    }
}

@Composable
fun CardDivider() {
    HorizontalDivider(
        Modifier.padding(vertical = 10.dp),
        thickness = 0.7.dp,
        color = MaterialTheme.colorScheme.outlineVariant,
    )
}

@Composable
fun HintText(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.padding(vertical = 2.dp),
        fontSize = 12.sp,
        lineHeight = 16.sp,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Pill badge showing status (`Đã cấp`, `Đang bật`, etc.). */
@Composable
fun StatusPill(text: String, ok: Boolean?) {
    val green = if (LocalDarkUi.current) Color(0xFF5BE49B) else Color(0xFF0A5E36)
    val bg = when (ok) {
        true -> green.copy(alpha = 0.18f)
        false -> MaterialTheme.colorScheme.error.copy(alpha = 0.16f)
        null -> MaterialTheme.colorScheme.surfaceVariant
    }
    val fg = when (ok) {
        true -> green
        false -> MaterialTheme.colorScheme.error
        null -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(
        Modifier
            .clip(CircleShape)
            .background(bg)
            .padding(horizontal = 10.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(6.dp).clip(CircleShape).background(fg))
        Spacer(Modifier.width(5.dp))
        Text(text, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = fg, maxLines = 1)
    }
}

/** Fast start, small overshoot, soft landing. */
internal val Drip = Easing { t ->
    val u = t - 1f
    1f + 2.4f * u * u * u + 1.4f * u * u
}

/** How far a drop between two places is pulled long: 0 at rest, 1 half way. */
internal fun pull(at: Float): Float = sin(Math.PI * abs(at - at.roundToInt())).toFloat()

/** Choice in a channel; a clear drop slides to the chosen label. */
@Composable
fun Segments(labels: List<String>, selected: Int, modifier: Modifier = Modifier, onSelect: (Int) -> Unit) {
    val dark = LocalDarkUi.current
    val art = LocalBackdrop.current
    val pane = remember { GlassPane() }
    val at by animateFloatAsState(selected.toFloat(), tween(380, easing = Drip), label = "segment")
    val channel = if (dark) Color.Black.copy(alpha = 0.26f) else Color(0xFF103036).copy(alpha = 0.12f)
    Row(
        modifier
            .fillMaxWidth()
            .glassHost(pane)
            .drawBehind {
                drawRoundRect(channel, cornerRadius = CornerRadius(size.height / 2))
                // A saved value may be none of the choices.
                if (selected !in labels.indices) return@drawBehind
                val cell = size.width / labels.size
                val gap = 3.dp.toPx()
                val pos = at.coerceIn(0f, labels.size - 1f)
                val more = cell * 0.10f * pull(pos)
                val left = (cell * pos + gap - more).coerceAtLeast(gap)
                val right = (cell * (pos + 1) - gap + more).coerceAtMost(size.width - gap)
                pane.draw(this, art, dark, Glass.drop(dark), 99.dp, Offset(left, gap), Size(right - left, size.height - 2 * gap))
            },
    ) {
        labels.forEachIndexed { i, label ->
            val on = i == selected
            Text(
                label,
                Modifier
                    .weight(1f)
                    .clip(CircleShape)
                    .selectable(on, role = Role.Tab) { onSelect(i) }
                    .padding(vertical = 11.dp, horizontal = 6.dp),
                fontSize = 12.5.sp,
                fontWeight = if (on) FontWeight.SemiBold else FontWeight.Medium,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Secondary button: a clear drop lying on the card. */
@Composable
fun GlassButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
    content: @Composable RowScope.() -> Unit,
) {
    val ink = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.45f)
    Row(
        modifier
            .minimumInteractiveComponentSize()
            .glass(Glass.drop(LocalDarkUi.current), 99.dp)
            .clip(CircleShape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .defaultMinSize(minWidth = 48.dp, minHeight = 42.dp)
            .padding(contentPadding),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CompositionLocalProvider(LocalContentColor provides ink) {
            ProvideTextStyle(MaterialTheme.typography.labelLarge) { content() }
        }
    }
}

/** The picture of a switch; the row around it takes the touch. The knob is a drop: long while it travels, round at rest. */
@Composable
internal fun DropSwitch(checked: Boolean, enabled: Boolean = true) {
    val at by animateFloatAsState(if (checked) 1f else 0f, tween(360, easing = Drip), label = "switch")
    val off = if (LocalDarkUi.current) Color(0xFF4A5F64) else Color(0xFF8FA3A6)
    Canvas(Modifier.size(50.dp, 28.dp).alpha(if (enabled) 1f else 0.45f)) {
        val on = at.coerceIn(0f, 1f)
        drawRoundRect(lerp(off, Fill, on), cornerRadius = CornerRadius(size.height / 2))
        val gap = 3.dp.toPx()
        val r = size.height / 2 - gap
        val half = r * (1 + 0.35f * pull(on))
        val x = (r + gap + (size.width - 2 * (r + gap)) * at).coerceIn(half + gap, size.width - half - gap)
        drawRoundRect(Color.White, Offset(x - half, gap), Size(2 * half, 2 * r), CornerRadius(r))
    }
}

@Composable
fun WarningCard(text: String, action: (@Composable () -> Unit)? = null) {
    SectionCard(tint = MaterialTheme.colorScheme.error.copy(alpha = 0.24f)) {
        Text(text, fontSize = 13.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurface)
        if (action != null) action()
    }
}

@Composable
fun SettingSwitch(
    title: String,
    description: String,
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .toggleable(checked, enabled, Role.Switch, onValueChange = onChange)
            .padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                title,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (description.isNotEmpty()) {
                Text(
                    description,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        DropSwitch(checked, enabled)
    }
}

/** [onDone] gets the chosen value once, when the finger lets go: every step would be written to the disk. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingSlider(
    title: String,
    value: Int,
    range: IntRange,
    label: @Composable (Int) -> String,
    onDone: (Int) -> Unit,
) {
    var draft by remember(value) { mutableIntStateOf(value.coerceIn(range.first, range.last)) }
    Column(Modifier.fillMaxWidth().padding(top = 4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(title, fontSize = 13.5.sp, color = MaterialTheme.colorScheme.onSurface)
            Text(label(draft), fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
        }
        val off = if (LocalDarkUi.current) Color(0xFF4A5F64) else Color(0xFF8FA3A6)
        val from = range.first.toFloat()
        val to = range.last.toFloat()
        val now = draft.toFloat()
        Slider(
            value = now,
            onValueChange = { draft = it.roundToInt() },
            onValueChangeFinished = { onDone(draft) },
            valueRange = from..to,
            thumb = { Box(Modifier.size(24.dp).shadow(3.dp, CircleShape).background(Color.White, CircleShape)) },
            track = {
                Canvas(Modifier.fillMaxWidth().height(6.dp)) {
                    drawRoundRect(off, cornerRadius = CornerRadius(size.height / 2))
                    drawRoundRect(Fill, size = Size(size.width * (now - from) / (to - from), size.height), cornerRadius = CornerRadius(size.height / 2))
                }
            },
        )
    }
}
