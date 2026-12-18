package com.simplecityapps.shuttle.ui.screens.library

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.simplecityapps.shuttle.ui.actions.OfflineModeSource
import com.simplecityapps.shuttle.ui.screens.sources.MediaSources
import com.simplecityapps.shuttle.ui.screens.sources.isLocal
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/** [enabled]: Offline mode is on. [available]: a server source exists, so there is something to take offline and the control shows. */
data class OfflineModeState(val enabled: Boolean = false, val available: Boolean = false)

/** The Library top bar's Offline mode switch. */
@ViewModelKey(OfflineModeViewModel::class)
@ContributesIntoMap(AppScope::class)
class OfflineModeViewModel @Inject constructor(
    private val offlineMode: OfflineModeSource,
    mediaSources: MediaSources,
) : ViewModel() {
    val uiState: StateFlow<OfflineModeState> = combine(offlineMode.observe(), mediaSources.enabledTypes) { enabled, types ->
        OfflineModeState(enabled = enabled, available = types.any { !it.isLocal })
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), OfflineModeState())

    fun toggle() = offlineMode.set(!uiState.value.enabled)
}
