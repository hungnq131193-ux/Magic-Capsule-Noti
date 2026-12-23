package com.horigin.app.ui.settings

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.horigin.app.R
import com.horigin.app.core.AppSettings
import com.horigin.app.core.SettingsData
import com.horigin.app.sources.FootballSource
import com.horigin.app.sources.LiveInfo
import com.horigin.app.sources.PriceSource
import com.horigin.app.ui.common.CardDivider
import com.horigin.app.ui.common.CardTitle
import com.horigin.app.ui.common.HintText
import com.horigin.app.ui.common.SectionCard
import com.horigin.app.ui.common.Segments
import com.horigin.app.ui.common.SettingSwitch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
internal fun FootballCard(settings: SettingsData) {
    val context = LocalContext.current
    var picking by remember { mutableStateOf(false) }
    val matches by FootballSource.matches.collectAsState()
    val trouble by FootballSource.trouble.collectAsState()
    val teams = remember(settings.footballTeams) { settings.footballTeams.mapNotNull(FootballSource.Team::of).sortedBy { it.name } }

    SectionCard {
        CardTitle(stringResource(R.string.football_title))
        SettingSwitch(
            title = stringResource(R.string.football_switch),
            description = stringResource(R.string.football_switch_desc),
            checked = settings.footballEnabled,
        ) { on ->
            AppSettings.edit { copy(footballEnabled = on) }
            if (on && teams.isEmpty()) picking = true
        }
        AnimatedVisibility(visible = settings.footballEnabled) {
            Column(Modifier.fillMaxWidth()) {
                CardDivider()
                if (teams.isEmpty()) HintText(stringResource(R.string.football_none))
                teams.forEach { t ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(t.name, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
                            if (t.id in matches) ValueText(matches[t.id]?.let { matchLine(it) } ?: stringResource(R.string.football_no_match))
                        }
                        TextButton(onClick = { AppSettings.edit { copy(footballTeams = footballTeams - t.line()) } }) {
                            Text(stringResource(R.string.football_remove))
                        }
                    }
                }
                trouble?.let {
                    Text(
                        stringResource(R.string.football_trouble, it),
                        fontSize = 12.5.sp,
                        lineHeight = 17.sp,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(onClick = { picking = true }, modifier = Modifier.weight(1f)) {
                        Text(stringResource(R.string.football_choose), maxLines = 1)
                    }
                    FilledTonalButton(
                        onClick = {
                            LiveInfo.tryFootball(context, settings)
                            Toast.makeText(context, R.string.look_try_hint, Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier.weight(1f),
                    ) { Text(stringResource(R.string.football_try), maxLines = 1) }
                }
            }
        }
    }

    if (picking) TeamPickerDialog(settings.footballTeams) { picking = false }
}

@Composable
private fun matchLine(m: FootballSource.Match): String =
    if (m.state == "pre") {
        val at = SimpleDateFormat("HH:mm EEEE dd/MM", Locale.forLanguageTag("vi")).format(Date(m.startMs))
        stringResource(R.string.football_next, m.home.name, m.away.name, at)
    } else if (m.completed) {
        "${m.home.name} ${m.home.goals ?: 0}–${m.away.goals ?: 0} ${m.away.name} · ${stringResource(R.string.football_over)}"
    } else {
        stringResource(R.string.football_live, m.home.name, m.home.goals ?: 0, m.away.goals ?: 0, m.away.name)
    }

@Composable
internal fun PriceCard(settings: SettingsData) {
    val gold by PriceSource.gold.collectAsState()
    val fuels by PriceSource.fuels.collectAsState()
    val waiting = stringResource(R.string.price_waiting)
    val off = stringResource(R.string.price_off)

    SectionCard {
        CardTitle(stringResource(R.string.price_title))
        HintText(stringResource(R.string.price_desc))
        Spacer(Modifier.height(4.dp))
        SettingSwitch(
            title = stringResource(R.string.gold_switch),
            description = if (!settings.goldEnabled) off else gold?.let {
                stringResource(R.string.gold_now, PriceSource.millions(it.buy), PriceSource.millions(it.sell))
            } ?: waiting,
            checked = settings.goldEnabled,
        ) { on -> AppSettings.edit { copy(goldEnabled = on, goldSeen = 0L) } }
        CardDivider()
        SettingSwitch(
            title = stringResource(R.string.fuel_switch),
            description = if (!settings.fuelEnabled) off else PriceSource.mainFuel(fuels)?.let {
                "${it.name}: ${PriceSource.dong(it.price(settings.fuelZone))}"
            } ?: waiting,
            checked = settings.fuelEnabled,
        ) { on -> AppSettings.edit { copy(fuelEnabled = on, fuelSeen = 0) } }
        AnimatedVisibility(visible = settings.fuelEnabled) {
            Column(Modifier.fillMaxWidth()) {
                Spacer(Modifier.height(6.dp))
                Segments(
                    labels = listOf(stringResource(R.string.fuel_zone, 1), stringResource(R.string.fuel_zone, 2)),
                    selected = settings.fuelZone - 1,
                ) { i -> if (i + 1 != settings.fuelZone) AppSettings.edit { copy(fuelZone = i + 1, fuelSeen = 0) } }
                Spacer(Modifier.height(4.dp))
                HintText(stringResource(R.string.fuel_zone_desc))
            }
        }
    }
}

/** Current value under a setting, in the accent colour like the weather's. */
@Composable
private fun ValueText(text: String) {
    Text(text, fontSize = 12.5.sp, lineHeight = 17.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.primary)
}

/** First the league, then its teams; ticks are saved at once and the choice may span leagues. */
@Composable
internal fun TeamPickerDialog(chosen: Set<String>, startAt: FootballSource.League? = null, onClose: () -> Unit) {
    val resources = LocalResources.current
    var league by remember { mutableStateOf(startAt) }
    val all = remember { FootballSource.parseTeams(resources.openRawResource(R.raw.football_teams).bufferedReader().use { it.readText() }) }
    val full = chosen.size >= FootballSource.MAX_TEAMS
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(league?.label ?: stringResource(R.string.football_pick_league)) },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.football_done)) } },
        dismissButton = {
            if (league != null) TextButton(onClick = { league = null }) { Text(stringResource(R.string.football_back)) }
        },
        text = {
            Column(Modifier.fillMaxWidth()) {
                HintText(stringResource(R.string.football_chosen, chosen.size, FootballSource.MAX_TEAMS))
                Spacer(Modifier.height(4.dp))
                // Each league starts at its top, not where the list before it was left.
                key(league) {
                    Column(Modifier.fillMaxWidth().heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                        val now = league
                        if (now == null) {
                            FootballSource.LEAGUES.forEach { l -> PickRow(l.label) { league = l } }
                        } else {
                            all[now.slug].orEmpty().forEach { t ->
                                val line = t.line()
                                val on = line in chosen
                                PickRow(t.name, checked = on, enabled = on || !full) {
                                    AppSettings.edit { copy(footballTeams = if (on) footballTeams - line else footballTeams + line) }
                                }
                            }
                        }
                    }
                }
            }
        },
    )
}

/** [checked] null = a row that leads on, without a tick box. */
@Composable
private fun PickRow(text: String, checked: Boolean? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val row = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
    Row(
        if (checked == null) row.clickable(onClick = onClick) else row.toggleable(checked, enabled, Role.Checkbox) { onClick() },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text,
            Modifier.weight(1f).padding(vertical = 11.dp, horizontal = 4.dp),
            style = MaterialTheme.typography.bodyLarge,
        )
        if (checked != null) Checkbox(checked = checked, onCheckedChange = null, enabled = enabled, modifier = Modifier.padding(end = 4.dp))
    }
}
