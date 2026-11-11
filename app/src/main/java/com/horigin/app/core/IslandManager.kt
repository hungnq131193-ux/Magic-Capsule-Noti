package com.horigin.app.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Priority queue of island contents. All mutating calls must come from the main thread. */
object IslandManager {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val items = MutableStateFlow<Map<IslandKind, IslandContent>>(emptyMap())
    private val expanded = MutableStateFlow(false)
    private val timers = HashMap<IslandKind, Job>()

    val dualEnabled = MutableStateFlow(true)
    val screenOn = MutableStateFlow(true)
    val fullscreen = MutableStateFlow(false)

    val uiState: StateFlow<IslandUiState> =
        combine(items, expanded, dualEnabled) { map, exp, dual -> resolveIsland(map.values, exp, dual) }
            .stateIn(scope, SharingStarted.Eagerly, IslandUiState())

    fun show(content: IslandContent, autoHideMs: Long? = null) {
        timers.remove(content.kind)?.cancel()
        items.value = items.value + (content.kind to content)
        if (autoHideMs != null) {
            timers[content.kind] = scope.launch {
                delay(autoHideMs)
                // Do not pull the panel away while the user has it open.
                while (expanded.value && uiState.value.primary?.kind == content.kind) delay(1000)
                timers.remove(content.kind)
                items.value = items.value - content.kind
            }
        }
    }

    fun hide(kind: IslandKind) {
        timers.remove(kind)?.cancel()
        if (kind in items.value) items.value = items.value - kind
    }

    fun hideNotif(key: String) {
        val current = items.value[IslandKind.NOTIF] as? IslandContent.Notif ?: return
        if (current.key == key) hide(IslandKind.NOTIF)
    }

    fun current(kind: IslandKind): IslandContent? = items.value[kind]

    fun clear() {
        timers.values.forEach { it.cancel() }
        timers.clear()
        items.value = emptyMap()
        expanded.value = false
    }

    fun setExpanded(value: Boolean) {
        expanded.value = value
    }

    fun toggleExpanded() {
        expanded.value = !expanded.value
    }
}
