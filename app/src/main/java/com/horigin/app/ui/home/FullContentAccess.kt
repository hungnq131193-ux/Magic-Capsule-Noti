package com.horigin.app.ui.home

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import com.horigin.app.R
import com.horigin.app.core.FullContent
import com.horigin.app.oem.OemIntents
import com.horigin.app.sources.NotifListener
import com.horigin.app.ui.common.SettingSwitch
import com.horigin.app.ui.common.WarningCard

internal class FullContentState(
    val supported: Boolean,
    val linked: Boolean,
    val hidden: Int,
    val error: String,
    val rebind: () -> Unit,
    val dismiss: () -> Unit,
    val set: (Boolean) -> Unit,
)

@Composable
internal fun rememberFullContent(resumeTick: Int): FullContentState {
    val context = LocalContext.current
    val app = context.applicationContext
    var changes by remember { mutableIntStateOf(0) }
    val dialog = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { changes++ }

    fun changed() {
        FullContent.resetHidden(app)
        NotifListener.bindAnew(app)
        changes++
    }

    return remember(resumeTick, changes) {
        FullContentState(
            supported = FullContent.isSupported(app),
            linked = FullContent.isLinked(app),
            hidden = FullContent.hiddenCount(app),
            error = FullContent.lastError(app),
            rebind = ::changed,
            dismiss = {
                FullContent.resetHidden(app)
                changes++
            },
        ) { on ->
            if (on) {
                FullContent.link(
                    context,
                    onPending = { dialog.launch(IntentSenderRequest.Builder(it).build()) },
                    onLinked = {
                        changed()
                        Toast.makeText(app, R.string.full_content_done, Toast.LENGTH_LONG).show()
                    },
                    onFailed = {
                        FullContent.noteError(app, it)
                        changes++
                        Toast.makeText(app, app.getString(R.string.full_content_failed, it), Toast.LENGTH_LONG).show()
                    },
                )
            } else {
                FullContent.unlink(app)
                changed()
            }
        }
    }
}

@Composable
internal fun FullContentWarning(state: FullContentState) {
    if (state.hidden == 0) return
    val context = LocalContext.current
    val hasPage = remember { FullContent.hasAssistantPage(context) }
    val text = buildString {
        append(stringResource(if (state.linked) R.string.full_content_still_hidden else R.string.full_content_warning, state.hidden))
        if (hasPage) append("\n\n").append(stringResource(R.string.full_content_way_assistant))
        if (state.supported && !state.linked) append("\n\n").append(stringResource(R.string.full_content_way_link))
        if (state.error.isNotEmpty() && !state.linked) append("\n\n").append(stringResource(R.string.full_content_failed, state.error))
    }
    WarningCard(text) {
        Column {
            if (hasPage) {
                TextButton(onClick = { OemIntents.startOrDetails(context, FullContent.assistantPage()) }) {
                    Text(stringResource(R.string.full_content_open_assistant))
                }
            }
            if (state.linked) {
                TextButton(onClick = state.rebind) { Text(stringResource(R.string.home_reconnect)) }
            } else if (state.supported) {
                TextButton(onClick = { state.set(true) }) { Text(stringResource(R.string.full_content_open)) }
            }
            TextButton(onClick = state.dismiss) { Text(stringResource(R.string.freeze_done)) }
        }
    }
}

@Composable
internal fun FullContentSwitch(state: FullContentState) {
    if (!state.supported) return
    SettingSwitch(
        title = stringResource(R.string.full_content_switch),
        description = stringResource(R.string.full_content_switch_desc),
        checked = state.linked,
        onChange = state.set,
    )
}
