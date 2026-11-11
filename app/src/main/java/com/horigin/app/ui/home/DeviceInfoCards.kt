package com.horigin.app.ui.home

import android.os.BatteryManager
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.horigin.app.R
import com.horigin.app.sources.DeviceInfo
import com.horigin.app.sources.RamSource
import com.horigin.app.ui.common.SectionCard
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

private data class Live(
    val ram: Pair<Long, Long>,
    val storage: Pair<Long, Long>,
    val battery: DeviceInfo.Battery,
)

/** Device, ROM, CPU, RAM, storage and battery cards; live values refresh every 2 s while visible. */
@Composable
fun DeviceInfoCards() {
    val context = LocalContext.current
    fun read() = Live(RamSource.read(context), DeviceInfo.storage(), DeviceInfo.battery(context))
    var live by remember { mutableStateOf(read()) }
    LaunchedEffect(Unit) {
        while (isActive) {
            delay(2000)
            live = read()
        }
    }

    InfoCard(R.string.info_device, DeviceInfo.model, DeviceInfo.device)
    InfoCard(R.string.info_rom, DeviceInfo.rom, DeviceInfo.android)
    InfoCard(R.string.info_cpu, DeviceInfo.cpu, stringResource(R.string.info_cores, DeviceInfo.cores, DeviceInfo.abi))
    UsageCard(R.string.info_ram, live.ram.first, live.ram.second)
    UsageCard(R.string.info_storage, live.storage.first, live.storage.second)

    val b = live.battery
    InfoCard(
        R.string.info_battery,
        stringResource(
            R.string.info_battery_line,
            b.percent,
            stringResource(if (b.charging) R.string.island_charging else R.string.island_on_battery),
        ),
        stringResource(
            R.string.info_battery_detail,
            b.temperatureC?.let { "%.1f".format(it) } ?: "--",
            b.voltageV?.let { "%.2f".format(it) } ?: "--",
            stringResource(
                when (b.health) {
                    BatteryManager.BATTERY_HEALTH_GOOD -> R.string.info_health_good
                    BatteryManager.BATTERY_HEALTH_UNKNOWN -> R.string.info_health_unknown
                    else -> R.string.info_health_other
                },
            ),
        ),
    )
}

@Composable
private fun InfoCard(title: Int, value: String, detail: String) {
    SectionCard {
        Text(stringResource(title), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Text(value, style = MaterialTheme.typography.titleMedium)
        if (detail.isNotBlank()) {
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun UsageCard(title: Int, used: Long, total: Long) {
    val percent = if (total > 0) (used * 100 / total).toInt() else 0
    SectionCard {
        Text(stringResource(title), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        Text(
            stringResource(R.string.info_used_of, gigabytes(used), gigabytes(total), percent),
            style = MaterialTheme.typography.titleMedium,
        )
        Spacer(Modifier.height(6.dp))
        LinearProgressIndicator(progress = { percent / 100f }, modifier = Modifier.fillMaxWidth())
    }
}

private fun gigabytes(bytes: Long): String = "%.1f GB".format(bytes / 1_073_741_824.0)
