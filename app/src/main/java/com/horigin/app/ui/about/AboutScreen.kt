package com.horigin.app.ui.about

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.widget.Toast
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.horigin.app.R
import com.horigin.app.core.DebugLog
import com.horigin.app.ui.common.SectionCard

@Composable
fun AboutScreen() {
    val context = LocalContext.current
    val info = remember { context.packageManager.getPackageInfo(context.packageName, 0) }

    SectionCard {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall)
        Text(stringResource(R.string.about_version, info.versionName.orEmpty(), info.longVersionCode.toInt()))
    }

    SectionCard {
        Text(stringResource(R.string.about_limits_title), style = MaterialTheme.typography.titleMedium)
        Spacer(Modifier.height(6.dp))
        Text(stringResource(R.string.about_limit_lock), style = MaterialTheme.typography.bodySmall)
        Text(stringResource(R.string.about_limit_touch), style = MaterialTheme.typography.bodySmall)
        Text(stringResource(R.string.about_limit_privacy), style = MaterialTheme.typography.bodySmall)
    }

    OutlinedButton(onClick = {
        val header = "H Origin ${info.versionName} (${info.longVersionCode}) | ${Build.MANUFACTURER} ${Build.MODEL} | " +
            "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}) | ${Build.DISPLAY}"
        val clipboard = context.getSystemService(ClipboardManager::class.java)
        clipboard.setPrimaryClip(ClipData.newPlainText("H Origin log", header + "\n" + DebugLog.dump()))
        Toast.makeText(context, R.string.about_log_copied, Toast.LENGTH_SHORT).show()
    }) { Text(stringResource(R.string.about_copy_log)) }
}
