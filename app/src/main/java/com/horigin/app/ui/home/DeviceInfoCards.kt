package com.horigin.app.ui.home

import android.os.BatteryManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.horigin.app.ui.common.glass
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

    val b = live.battery
    val batteryLine = stringResource(
        R.string.info_battery_line,
        b.percent,
        stringResource(if (b.charging) R.string.island_charging else R.string.island_on_battery),
    )
    val batteryDetail = stringResource(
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
    )
    SectionCard {
        InfoRow(R.string.info_device, DeviceInfo.model, DeviceInfo.device)
        InfoRow(R.string.info_rom, DeviceInfo.rom, DeviceInfo.android)
        InfoRow(R.string.info_cpu, DeviceInfo.cpu, stringResource(R.string.info_cores, DeviceInfo.cores, DeviceInfo.abi))
        InfoRow(R.string.info_battery, batteryLine, batteryDetail)
    }
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        UsageTile(R.string.info_ram, live.ram.first, live.ram.second, Modifier.weight(1f))
        UsageTile(R.string.info_storage, live.storage.first, live.storage.second, Modifier.weight(1f))
    }
}

@Composable
private fun InfoRow(title: Int, value: String, detail: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
        Text(
            stringResource(title),
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(84.dp),
        )
        Column(Modifier.weight(1f)) {
            Text(value, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
            if (detail.isNotBlank()) {
                Text(detail, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun UsageTile(title: Int, used: Long, total: Long, modifier: Modifier) {
    val percent = if (total > 0) (used * 100 / total).toInt() else 0
    Column(modifier.glass().padding(14.dp)) {
        Text(stringResource(title), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            "$percent%",
            fontSize = 24.sp,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onSurface,
        )
        Text(
            "${gigabytes(used)} / ${gigabytes(total)}",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        LinearProgressIndicator(
            progress = { percent / 100f },
            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
            drawStopIndicator = {},
            gapSize = 0.dp,
        )
    }
}

private fun gigabytes(bytes: Long): String = "%.1f GB".format(bytes / 1_073_741_824.0)
