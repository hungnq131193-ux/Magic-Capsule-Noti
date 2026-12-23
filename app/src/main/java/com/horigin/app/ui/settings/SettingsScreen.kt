package com.horigin.app.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.horigin.app.R
import com.horigin.app.capsule.Ambient
import com.horigin.app.capsule.IslandExtras
import com.horigin.app.core.AppSettings
import com.horigin.app.core.SettingsData
import com.horigin.app.sources.Lunar
import com.horigin.app.sources.WeatherSource
import com.horigin.app.ui.common.CardDivider
import com.horigin.app.ui.common.CardTitle
import com.horigin.app.ui.common.HintText
import com.horigin.app.ui.common.SectionCard
import com.horigin.app.ui.common.Segments
import com.horigin.app.ui.common.SettingSwitch
import java.text.DateFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

private val restChoices = listOf(0, 2, 5, 10)
private val timerChoices = listOf(5, 10, 15, 30, 60)

/** Tab 3 ("Tiện ích"): information in turns, football, prices, pinned reminders, and quick countdown timers. */
@Composable
fun SettingsScreen(settings: SettingsData) {
    TurnsCard(settings)
    FootballCard(settings)
    PriceCard(settings)
    PinCard(settings)
    TimerCard(settings)
}

/** Weather, lunar date and charging share the capsule, so they share a card and the rest between rounds. */
@Composable
private fun TurnsCard(settings: SettingsData) {
    var picking by remember { mutableStateOf(false) }
    val liveWeather by WeatherSource.current.collectAsState()

    SectionCard {
        CardTitle(stringResource(R.string.turns_title))
        HintText(stringResource(R.string.turns_desc))
        Spacer(Modifier.height(4.dp))
        SettingSwitch(
            title = stringResource(R.string.feat_weather),
            description = stringResource(R.string.feat_weather_desc),
            checked = settings.weatherEnabled,
        ) { on ->
            AppSettings.edit { copy(weatherEnabled = on) }
            if (on && settings.weatherLat.isEmpty()) picking = true
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                val placeLabel = settings.weatherPlace.ifEmpty { stringResource(R.string.feat_weather_place_none) }
                Text(
                    stringResource(R.string.feat_weather_place, placeLabel),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                val cur = liveWeather
                if (settings.weatherEnabled && cur != null) {
                    Text(
                        "${WeatherSource.emoji(cur)} ${cur.tempC}°C · ${stringResource(WeatherSource.label(cur.code))}",
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
            Spacer(Modifier.width(8.dp))
            FilledTonalButton(onClick = { picking = true }) {
                Text(stringResource(R.string.feat_weather_choose))
            }
        }
        CardDivider()
        SettingSwitch(
            title = stringResource(R.string.feat_lunar),
            description = stringResource(R.string.feat_lunar_desc, Ambient.lunarDate(LocalContext.current, Lunar.of(LocalDate.now()))),
            checked = settings.lunarEnabled,
        ) { on -> AppSettings.edit { copy(lunarEnabled = on) } }
        CardDivider()
        SettingSwitch(
            title = stringResource(R.string.feat_charge),
            description = stringResource(R.string.feat_charge_desc),
            checked = settings.chargeEnabled,
        ) { on -> AppSettings.edit { copy(chargeEnabled = on) } }
        CardDivider()
        Text(stringResource(R.string.turns_rest), fontSize = 13.5.sp, color = MaterialTheme.colorScheme.onSurface)
        Spacer(Modifier.height(6.dp))
        Segments(
            labels = restChoices.map { if (it == 0) stringResource(R.string.turns_rest_none) else stringResource(R.string.turns_rest_minutes, it) },
            selected = restChoices.indexOf(settings.ambientRestMin),
        ) { i -> AppSettings.edit { copy(ambientRestMin = restChoices[i]) } }
        Spacer(Modifier.height(4.dp))
        HintText(stringResource(R.string.turns_rest_desc))
    }

    if (picking) {
        PlacePickerDialog(
            onPick = { place ->
                AppSettings.edit {
                    copy(
                        weatherEnabled = true,
                        weatherPlace = place.name,
                        weatherLat = "%.4f".format(Locale.US, place.latitude),
                        weatherLon = "%.4f".format(Locale.US, place.longitude),
                    )
                }
                picking = false
            },
            onClose = { picking = false },
        )
    }
}

@Composable
private fun PinCard(settings: SettingsData) {
    val appContext = LocalContext.current.applicationContext
    var note by remember { mutableStateOf("") }

    SectionCard {
        CardTitle(stringResource(R.string.pin_card_title))
        if (settings.pinnedNote.isNotEmpty()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.pin_now, settings.pinnedNote),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { IslandExtras.unpin(appContext) }) {
                    Text(stringResource(R.string.pin_clear))
                }
            }
        }
        OutlinedTextField(
            value = note,
            onValueChange = { note = it },
            singleLine = true,
            label = { Text(stringResource(R.string.pin_hint)) },
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
        )
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            FilledTonalButton(
                enabled = note.isNotBlank(),
                onClick = {
                    IslandExtras.pin(appContext, note)
                    note = ""
                },
            ) { Text(stringResource(R.string.pin_do)) }
        }
        Spacer(Modifier.height(4.dp))
        HintText(stringResource(R.string.pin_desc))
    }
}

@Composable
private fun TimerCard(settings: SettingsData) {
    val appContext = LocalContext.current.applicationContext
    var label by remember { mutableStateOf("") }
    val running = settings.timerEndMs > System.currentTimeMillis()

    SectionCard {
        CardTitle(stringResource(R.string.timer_card_title))
        if (running) {
            val at = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(settings.timerEndMs))
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(top = 4.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer)
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.timer_running, settings.timerLabel, at),
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                OutlinedButton(onClick = { IslandExtras.cancelTimer(appContext) }) {
                    Text(stringResource(R.string.timer_cancel))
                }
            }
        } else {
            OutlinedTextField(
                value = label,
                onValueChange = { label = it },
                singleLine = true,
                label = { Text(stringResource(R.string.timer_hint)) },
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            )
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (m in timerChoices) {
                    FilledTonalButton(
                        onClick = {
                            IslandExtras.startTimer(appContext, m, label)
                            label = ""
                        },
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 8.dp),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(stringResource(R.string.timer_minutes, m), fontSize = 13.sp, maxLines = 1)
                    }
                }
            }
        }
    }
}

/** Searches a place by name (Open-Meteo geocoding) so no location permission is needed. */
@Composable
private fun PlacePickerDialog(onPick: (WeatherSource.Place) -> Unit, onClose: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<WeatherSource.Place>?>(null) }
    var searching by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.feat_weather_choose)) },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.weather_cancel)) } },
        text = {
            Column {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        label = { Text(stringResource(R.string.weather_search_hint)) },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.weight(1f),
                    )
                    Spacer(Modifier.width(8.dp))
                    FilledTonalButton(
                        enabled = query.isNotBlank() && !searching,
                        onClick = {
                            searching = true
                            scope.launch {
                                results = WeatherSource.search(query)
                                searching = false
                            }
                        },
                    ) { Text(stringResource(if (searching) R.string.weather_searching else R.string.weather_search)) }
                }
                val list = results
                if (list != null && list.isEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    HintText(stringResource(R.string.weather_no_result))
                }
                Column(Modifier.heightIn(max = 280.dp).verticalScroll(rememberScrollState())) {
                    for (place in list.orEmpty()) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .clickable { onPick(place) }
                                .padding(vertical = 8.dp, horizontal = 4.dp),
                        ) {
                            Text(place.name, style = MaterialTheme.typography.bodyLarge)
                            if (place.detail.isNotEmpty()) {
                                Text(
                                    place.detail,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
    )
}
