package com.horigin.app.ui.grip

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.hihonor.smartgripkit.SmartGripEventManager
import com.horigin.app.R
import com.horigin.app.core.AppSettings
import com.horigin.app.core.PermissionChecker
import com.horigin.app.core.SettingsData
import com.horigin.app.grip.CallWatch
import com.horigin.app.grip.GripRules
import com.horigin.app.grip.GripSense
import com.horigin.app.oem.OemIntents
import com.horigin.app.overlay.CallButtons
import com.horigin.app.overlay.HonorGlass
import com.horigin.app.sources.NotifListener
import com.horigin.app.ui.common.CardTitle
import com.horigin.app.ui.common.GlassButton
import com.horigin.app.ui.common.HintText
import com.horigin.app.ui.common.SectionCard
import com.horigin.app.ui.common.Segments
import com.horigin.app.ui.common.SettingSlider
import com.horigin.app.ui.common.SettingSwitch
import com.horigin.app.ui.common.WarningCard

private const val TRY_KEY = "try"
private const val TRY_MS = 20_000L

@Composable
fun GripScreen(settings: SettingsData, notifAccess: Boolean, resumeTick: Int) {
    val context = LocalContext.current
    val reading by GripSense.reading.collectAsState()
    val overlay = remember(resumeTick) { PermissionChecker.canDrawOverlays(context) }

    // Listens while this tab is in front, whatever the switch says; every return asks for the permission anew.
    LifecycleResumeEffect(Unit) {
        val user = Any()
        GripSense.use(context, user)
        onPauseOrDispose { GripSense.release(context, user) }
    }

    HandCard(settings, reading, overlay)
    if (settings.gripEnabled && !notifAccess) {
        NeedCard(R.string.grip_need_access, R.string.perm_grant_action) {
            OemIntents.startOrDetails(context, Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
    }
    if (settings.gripEnabled && !overlay) {
        NeedCard(R.string.grip_need_overlay, R.string.perm_grant_action) { OemIntents.openOverlaySettings(context) }
    }
    if (settings.gripMode == GripRules.AUTO) {
        when (reading.support) {
            SmartGripEventManager.SMART_GRIP_NO_PERMISSION -> NeedCard(R.string.grip_need_motion, R.string.grip_open_settings) {
                OemIntents.startOrDetails(context, Intent(Settings.ACTION_PRIVACY_SETTINGS))
            }
            SmartGripEventManager.SMART_GRIP_SETTING_OFF -> NeedCard(R.string.grip_need_freegrip, R.string.grip_open_settings) {
                OemIntents.startOrDetails(context, Intent(Settings.ACTION_SETTINGS))
            }
        }
    }

    SectionCard {
        CardTitle(stringResource(R.string.grip_title))
        SettingSwitch(
            title = stringResource(R.string.grip_switch),
            description = stringResource(R.string.grip_switch_desc),
            checked = settings.gripEnabled,
        ) { on ->
            AppSettings.edit { copy(gripEnabled = on) }
            if (on) NotifListener.ensureBound(context)
            if (on && notifAccess && !overlay) OemIntents.openOverlaySettings(context)
        }
    }

    SectionCard {
        CardTitle(stringResource(R.string.grip_place_title))
        Segments(
            listOf(R.string.grip_auto, R.string.grip_left, R.string.grip_right).map { stringResource(it) },
            settings.gripMode,
            Modifier.padding(vertical = 8.dp),
        ) { AppSettings.edit { copy(gripMode = it) } }
        HintText(stringResource(R.string.grip_place_hint))
        // The slider goes up to the right; the setting counts from the top.
        SettingSlider(
            title = stringResource(R.string.grip_height),
            value = 100 - settings.gripHeight,
            range = 100 - GripRules.LOWEST..100 - GripRules.HIGHEST,
            label = { stringResource(R.string.grip_height_val, it) },
        ) { AppSettings.edit { copy(gripHeight = 100 - it) } }
        OrderRow(R.string.grip_order_one, R.string.grip_order_top, R.string.grip_order_bottom, settings.gripAnswerTop) {
            AppSettings.edit { copy(gripAnswerTop = it) }
        }
        // Only the phone's own report knows of two hands.
        if (settings.gripMode == GripRules.AUTO) {
            OrderRow(R.string.grip_order_both, R.string.grip_order_left, R.string.grip_order_right, settings.gripAnswerLeft) {
                AppSettings.edit { copy(gripAnswerLeft = it) }
            }
        }
        HintText(stringResource(R.string.grip_order_hint))
    }

    LogCard(settings, reading, overlay)
}

/** Where Answer goes; [first] is what [firstOn] = true stands for. */
@Composable
private fun OrderRow(title: Int, first: Int, second: Int, firstOn: Boolean, onChange: (Boolean) -> Unit) {
    Text(
        stringResource(title),
        Modifier.padding(top = 10.dp),
        fontSize = 13.5.sp,
        color = MaterialTheme.colorScheme.onSurface,
    )
    Segments(
        listOf(stringResource(first), stringResource(second)),
        if (firstOn) 0 else 1,
        Modifier.padding(vertical = 8.dp),
    ) { onChange(it == 0) }
}

/** The phone in the hand with both buttons where they will be, and a try-out of them. */
@Composable
private fun HandCard(settings: SettingsData, reading: GripSense.Reading, overlay: Boolean) {
    val context = LocalContext.current
    val ink = MaterialTheme.colorScheme.onSurface
    val lit = MaterialTheme.colorScheme.primary
    val dim = MaterialTheme.colorScheme.outlineVariant
    SectionCard {
        Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            Canvas(Modifier.fillMaxWidth().height(150.dp).padding(vertical = 8.dp)) {
                val high = size.height
                val wide = high * 0.48f
                val left = (size.width - wide) / 2
                drawRoundRect(ink, Offset(left, 0f), Size(wide, high), CornerRadius(16.dp.toPx()), Stroke(3.dp.toPx()))
                drawCircle(ink, 3.dp.toPx(), Offset(left + wide / 2, 12.dp.toPx()))
                val mark = Size(8.dp.toPx(), 56.dp.toPx())
                val top = high * 0.55f - mark.height / 2
                val gap = 8.dp.toPx()
                val both = reading.hand == GripRules.HANDS_BOTH
                val round = CornerRadius(mark.width / 2)
                val side = GripRules.side(settings.gripMode, reading.hand, CallButtons.lastSide ?: settings.gripSide)
                val button = wide * 0.2f
                val spots = GripRules.place(
                    side, wide.toInt(), high.toInt(), settings.gripHeight,
                    button.toInt(), (button * 0.2f).toInt(), (button * 0.4f).toInt(), settings.gripAnswerTop, settings.gripAnswerLeft,
                )
                drawCircle(Color(CallButtons.ANSWER), button / 2, Offset(left + spots.answerX, spots.answerY.toFloat()))
                drawCircle(Color(CallButtons.DECLINE), button / 2, Offset(left + spots.declineX, spots.declineY.toFloat()))
                drawRoundRect(if (both || reading.hand == GripRules.HAND_LEFT) lit else dim, Offset(left - gap - mark.width, top), mark, round)
                drawRoundRect(if (both || reading.hand == GripRules.HAND_RIGHT) lit else dim, Offset(left + wide + gap, top), mark, round)
            }
            Text(
                stringResource(
                    when (reading.hand) {
                        GripRules.HAND_LEFT -> R.string.grip_hand_left
                        GripRules.HAND_RIGHT -> R.string.grip_hand_right
                        GripRules.HANDS_BOTH -> R.string.grip_hand_both
                        GripRules.NOT_HELD -> R.string.grip_hand_none
                        else -> R.string.grip_hand_unknown
                    },
                ),
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                color = ink,
            )
            Text(
                stringResource(
                    when {
                        reading.listening -> R.string.grip_sense_ok
                        reading.support == SmartGripEventManager.SMART_GRIP_SUPPORT -> R.string.grip_sense_waiting
                        reading.support == SmartGripEventManager.SMART_GRIP_SETTING_OFF -> R.string.grip_sense_off
                        reading.support == SmartGripEventManager.SMART_GRIP_NO_PERMISSION -> R.string.grip_sense_no_permission
                        else -> R.string.grip_sense_unsupported
                    },
                ),
                fontSize = 13.sp,
                lineHeight = 18.sp,
                textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            GlassButton(
                onClick = {
                    if (overlay) tryOut(context.applicationContext) else OemIntents.openOverlaySettings(context)
                },
            ) { Text(stringResource(R.string.grip_try)) }
        }
    }
}

private fun tryOut(context: Context) {
    fun tell(text: Int) = Toast.makeText(context, text, Toast.LENGTH_SHORT).show()
    // Never in the place of a real call.
    if (CallButtons.showing.let { it != null && it != TRY_KEY }) return
    CallButtons.show(
        context, TRY_KEY, R.string.grip_answer, { tell(R.string.grip_try_answered) }, { tell(R.string.grip_try_declined) }, TRY_MS,
    )
}

@Composable
private fun NeedCard(text: Int, action: Int, onClick: () -> Unit) {
    WarningCard(stringResource(text)) {
        Spacer(Modifier.height(6.dp))
        Button(onClick = onClick) { Text(stringResource(action)) }
    }
}

@Composable
private fun LogCard(settings: SettingsData, reading: GripSense.Reading, overlay: Boolean) {
    val context = LocalContext.current
    val log by CallWatch.log.collectAsState()
    SectionCard {
        CardTitle(stringResource(R.string.grip_log_title))
        if (log.isEmpty()) HintText(stringResource(R.string.grip_log_empty)) else log.take(5).forEach { HintText(it) }
        HintText(stringResource(R.string.grip_log_hint))
        Spacer(Modifier.height(6.dp))
        GlassButton(
            onClick = {
                val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName
                val report = "Magic Capsule Noti $version, AI FreeGrip\n" +
                    "${Build.MODEL}, Android ${Build.VERSION.RELEASE} (${Build.DISPLAY})\n" +
                    "$reading\non=${settings.gripEnabled} side=${settings.gripMode} answerTop=${settings.gripAnswerTop} " +
                    "answerLeft=${settings.gripAnswerLeft} glass=${HonorGlass.state} ${HonorGlass.failure} overlay=$overlay " +
                    "access=${NotifListener.connected.value}\n" + log.joinToString("\n")
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("AI FreeGrip", report))
                Toast.makeText(context, R.string.grip_copied, Toast.LENGTH_SHORT).show()
            },
        ) { Text(stringResource(R.string.grip_copy)) }
    }
}
