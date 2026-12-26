package com.simplecityapps.shuttle.ui.shell

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.settings.AppearanceSettings
import com.simplecityapps.shuttle.settings.ReadSetting
import com.simplecityapps.shuttle.ui.common.PendingEvent
import com.simplecityapps.shuttle.ui.common.PendingEvents
import com.simplecityapps.shuttle.ui.screens.sources.ConnectServer
import com.simplecityapps.shuttle.ui.screens.sources.servers.TakeLocalNetworkPrompt
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ShellUiState(
    /**
     * The tab the app opens on: Home when Show Home on launch is on, else Library. Read once, so a change in
     * Settings applies from the next launch, and back at the root of another tab keeps returning to this one.
     */
    val startTab: ShellTab,
    val events: List<PendingEvent<ShellEvent>> = emptyList(),
    /** True while the screen should ask for local-network access. */
    val localNetworkRequested: Boolean = false,
)

sealed interface ShellEvent {
    /** The server rejected [type]'s session and it was cleared, so the user must sign in again. */
    data class ServerSignedOut(val type: MediaProviderType) : ShellEvent

    /** [type] wouldn't accept an edit to one of its playlists, so the server doesn't have the change. */
    data class PlaylistEditRefused(val type: MediaProviderType) : ShellEvent
}

/** The shell's launch state, from Settings, what it tells the user about their servers, and the local-network prompt. */
@ViewModelKey(ShellViewModel::class)
@ContributesIntoMap(AppScope::class)
class ShellViewModel @Inject constructor(
    readSetting: ReadSetting,
    serverSessions: ServerSessions,
    playlistEditRefusals: PlaylistEditRefusals,
    private val connectServer: ConnectServer,
    private val takeLocalNetworkPrompt: TakeLocalNetworkPrompt,
) : ViewModel() {
    private val startTab = if (readSetting(AppearanceSettings.ShowHomeOnLaunch)) ShellTab.Home else ShellTab.Library
    private val events = PendingEvents<ShellEvent>()
    private val localNetworkRequested = MutableStateFlow(false)

    val uiState: StateFlow<ShellUiState> = combine(events.flow, localNetworkRequested) { pending, requested ->
        ShellUiState(startTab = startTab, events = pending, localNetworkRequested = requested)
    }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ShellUiState(startTab))

    init {
        viewModelScope.launch {
            serverSessions.expired.collect { events.post(ShellEvent.ServerSignedOut(it)) }
        }
        viewModelScope.launch {
            playlistEditRefusals.refused.collect { events.post(ShellEvent.PlaylistEditRefused(it)) }
        }
    }

    fun onEventHandled(id: Long) = events.consume(id)

    /** The shell came to the foreground. */
    fun onResume() {
        if (takeLocalNetworkPrompt()) localNetworkRequested.value = true
    }

    /** The user answered the prompt. Nothing to do on a grant: the next request to the server succeeds. */
    fun onLocalNetworkResult() {
        localNetworkRequested.value = false
    }

    /** The sign-in dialog opened from a sign-out snackbar succeeded. */
    fun onServerConnected(type: MediaProviderType) = connectServer(type)
}
