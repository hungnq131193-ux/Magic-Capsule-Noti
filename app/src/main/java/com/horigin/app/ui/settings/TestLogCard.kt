package com.horigin.app.ui.settings

import android.widget.Toast
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.horigin.app.R
import com.horigin.app.capsule.MediaCapsuleTracker
import com.horigin.app.core.DebugLog
import com.horigin.app.core.Diag
import com.horigin.app.ui.common.CardTitle
import com.horigin.app.ui.common.SectionCard

private val marks = listOf(
    R.string.testlog_music_missing to "MUSIC playing, no capsule",
    R.string.testlog_no_player to "MUSIC capsule tapped, our player did not open",
    R.string.testlog_banner to "H Origin itself popped up as a banner",
    R.string.testlog_after_shade to "MESSAGE capsule only after pulling the shade",
    R.string.testlog_missing to "MESSAGE no capsule at all",
    R.string.testlog_ok to "capsule appeared as expected",
)

/** The app cannot see what the system draws, so the user marks it in the log. */
@Composable
fun TestLogCard() {
    val context = LocalContext.current
    SectionCard {
        CardTitle(stringResource(R.string.testlog_title))
        Text(
            stringResource(R.string.testlog_desc),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        for ((label, line) in marks) {
            OutlinedButton(
                modifier = Modifier.fillMaxWidth(),
                onClick = {
                    DebugLog.log("USER", line)
                    Diag.state(context)
                    MediaCapsuleTracker.logState(context)
                    Toast.makeText(context, R.string.testlog_marked, Toast.LENGTH_SHORT).show()
                },
            ) { Text(stringResource(label)) }
        }
        Button(
            modifier = Modifier.fillMaxWidth(),
            onClick = {
                Diag.state(context)
                MediaCapsuleTracker.logState(context)
                DebugLog.share(context)
            },
        ) { Text(stringResource(R.string.testlog_send)) }
    }
}
