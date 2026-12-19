package com.horigin.app.ui.common

import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.horigin.app.R
import com.horigin.app.capsule.CapsulePolicy
import com.horigin.app.sources.NotifListener
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class AppEntry(val pkg: String, val label: String, val icon: ImageBitmap?)

/**
 * Discovers user-visible apps (launcher, dialer, SMS, browser) plus any app observed posting
 * notifications during this session, without requiring QUERY_ALL_PACKAGES.
 */
private fun loadApps(context: Context, extraPkgs: Set<String>): List<AppEntry> {
    val pm = context.packageManager
    val selfPkg = context.packageName
    val map = LinkedHashMap<String, ApplicationInfo?>()

    val intents = listOf(
        Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
        Intent(Intent.ACTION_DIAL),
        Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:")),
        Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com")),
    )
    for (intent in intents) {
        val resolved = try {
            pm.queryIntentActivities(intent, 0)
        } catch (_: Exception) {
            emptyList()
        }
        for (ri in resolved) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (CapsulePolicy.isCandidatePackage(pkg, selfPkg) && pkg !in map) {
                map[pkg] = ri.activityInfo.applicationInfo
            }
        }
    }

    for (pkg in NotifListener.seenPackages() + extraPkgs) {
        if (!CapsulePolicy.isCandidatePackage(pkg, selfPkg) || pkg in map) continue
        val info = NotifListener.cachedAppInfo(pkg) ?: try {
            pm.getApplicationInfo(pkg, 0)
        } catch (_: Exception) {
            null
        }
        map[pkg] = info
    }

    return map.entries
        .map { (pkg, appInfo) ->
            val info = appInfo ?: try {
                pm.getApplicationInfo(pkg, 0)
            } catch (_: Exception) {
                null
            }
            val label = try {
                info?.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() }
            } catch (_: Exception) {
                null
            } ?: pkg
            val icon = try {
                info?.loadIcon(pm)?.toBitmap(72, 72)?.asImageBitmap()
            } catch (_: Exception) {
                null
            }
            AppEntry(pkg = pkg, label = label, icon = icon)
        }
        .sortedBy { it.label.lowercase() }
}

@Composable
fun AppPickerDialog(
    title: String,
    allApps: Boolean,
    selected: Set<String>,
    blocked: Set<String>,
    onUpdate: (allApps: Boolean, selected: Set<String>, blocked: Set<String>) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    val knownPkgs = remember { selected + blocked }
    val apps by produceState<List<AppEntry>?>(initialValue = null, knownPkgs) {
        value = withContext(Dispatchers.IO) { loadApps(context, knownPkgs) }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.done)) } },
        text = {
            val list = apps
            if (list == null) {
                Text(stringResource(R.string.picker_loading))
            } else {
                val needle = query.trim().lowercase()
                val filtered = remember(list, needle) {
                    if (needle.isEmpty()) {
                        list
                    } else {
                        list.filter {
                            it.label.lowercase().contains(needle) || it.pkg.lowercase().contains(needle)
                        }
                    }
                }
                Column(Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        placeholder = { Text(stringResource(R.string.picker_search_hint)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = if (allApps) {
                                if (blocked.isEmpty()) {
                                    stringResource(R.string.picker_status_all)
                                } else {
                                    stringResource(R.string.picker_status_all_except, blocked.size)
                                }
                            } else {
                                stringResource(R.string.picker_status_selected, selected.size)
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            enabled = filtered.isNotEmpty(),
                            onClick = {
                                val pkgs = filtered.mapTo(HashSet()) { it.pkg }
                                if (allApps) {
                                    onUpdate(true, selected, if (needle.isEmpty()) emptySet() else blocked - pkgs)
                                } else {
                                    onUpdate(false, selected + pkgs, blocked)
                                }
                            },
                        ) { Text(stringResource(R.string.picker_select_all)) }
                        TextButton(
                            enabled = filtered.isNotEmpty() || selected.isNotEmpty() || allApps,
                            onClick = {
                                val pkgs = filtered.mapTo(HashSet()) { it.pkg }
                                if (needle.isEmpty()) {
                                    // Clear everything and switch to per-app selection so user can pick specific apps.
                                    onUpdate(false, emptySet(), blocked)
                                } else if (allApps) {
                                    onUpdate(true, selected, blocked + pkgs)
                                } else {
                                    onUpdate(false, selected - pkgs, blocked)
                                }
                            },
                        ) { Text(stringResource(R.string.picker_clear_all)) }
                    }
                    Spacer(Modifier.height(4.dp))
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                        items(filtered, key = { it.pkg }) { app ->
                            val enabled = if (allApps) app.pkg !in blocked else app.pkg in selected
                            val toggle = {
                                if (allApps) {
                                    val nextBlocked = if (enabled) blocked + app.pkg else blocked - app.pkg
                                    onUpdate(true, selected, nextBlocked)
                                } else {
                                    val nextSelected = if (enabled) selected - app.pkg else selected + app.pkg
                                    onUpdate(false, nextSelected, blocked)
                                }
                            }
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clickable(onClick = toggle)
                                    .padding(vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (app.icon != null) {
                                    Image(app.icon, contentDescription = null, modifier = Modifier.size(36.dp))
                                } else {
                                    Spacer(Modifier.size(36.dp))
                                }
                                Spacer(Modifier.width(12.dp))
                                Text(app.label, Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Switch(
                                    checked = enabled,
                                    onCheckedChange = { toggle() },
                                    colors = SwitchDefaults.colors(
                                        checkedTrackColor = MaterialTheme.colorScheme.primary,
                                        checkedThumbColor = Color.White,
                                        uncheckedTrackColor = MaterialTheme.colorScheme.surfaceVariant,
                                        uncheckedBorderColor = MaterialTheme.colorScheme.outline,
                                    ),
                                )
                            }
                        }
                    }
                }
            }
        },
    )
}
