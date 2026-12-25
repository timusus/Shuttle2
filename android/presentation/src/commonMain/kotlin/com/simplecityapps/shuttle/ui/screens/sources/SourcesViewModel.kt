package com.simplecityapps.shuttle.ui.screens.sources

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.simplecityapps.mediaprovider.SongImportState
import com.simplecityapps.mediaprovider.SongImportStateProvider
import com.simplecityapps.shuttle.entitlement.ObserveAddServerResumes
import com.simplecityapps.shuttle.entitlement.ObserveServerStreamingNeedsPro
import com.simplecityapps.shuttle.entitlement.TryAddServer
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.persistence.SourceReachability
import com.simplecityapps.shuttle.persistence.SourceStateStore
import com.simplecityapps.shuttle.ui.screens.library.ScanProgress
import com.simplecityapps.shuttle.ui.screens.sources.servers.ForgetServer
import com.simplecityapps.shuttle.ui.screens.sources.servers.ReadServerAccount
import com.simplecityapps.shuttle.ui.screens.sources.servers.ServerNeedsLocalNetwork
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** A media server in Sources, [connected] when the library imports from it, with its import's [status] and its [songs] once the library has loaded. */
data class ServerSource(
    val type: MediaProviderType,
    val connected: Boolean,
    val status: SourceStatus = SourceStatus.Idle,
    val songs: Int? = null,
    /** When an import from it last completed, if one has. */
    val updated: Instant? = null,
    /** How many songs the server counts but doesn't return on a full listing, if it comes up short. */
    val listingShortfall: Int = 0,
    /** The saved account as "user@host", if the server has one. */
    val account: String? = null,
    /** Whether it can't be reached until the user grants local-network access. */
    val needsLocalNetwork: Boolean = false,
)

data class SourcesUiState(
    /** Whether the library imports this device's music. */
    val thisDevice: Boolean = false,
    /** Access to this device's music; null until Android's side reports it. */
    val musicAccess: MusicAccess? = null,
    /** The MediaStore provider ignores the folder lists. */
    val usesAndroidProvider: Boolean = false,
    val folders: FolderLists = FolderLists(),
    /** Any source's import while one runs; iOS's scan row shows it. */
    val scan: ScanProgress? = null,
    /** The last import's failure message, cleared as soon as another starts; iOS's scan row shows it. */
    val scanError: String? = null,
    /** This device's own import, for its card: [scan] and [scanError] follow whichever source reported last. */
    val deviceStatus: SourceStatus = SourceStatus.Idle,
    /** Songs from this device, once the library has loaded. */
    val deviceSongs: Int? = null,
    /** When an import of this device's music last completed, if one has. */
    val deviceUpdated: Instant? = null,
    /** Files that crashed a tag read, left unread until a retry. */
    val deviceSkippedFiles: Int = 0,
    val servers: List<ServerSource> = ServerTypes.map { ServerSource(it, connected = false) },
    /** False until the enabled sources have been read: [servers] is all disconnected before then. */
    val loaded: Boolean = false,
    /** When any import last finished, if one ever has: iOS's scan row shows it. */
    val lastImport: Instant? = null,
    /** Whether adding a server needs Pro, so its row carries the Pro badge. */
    val serverNeedsPro: Boolean = false,
)

sealed interface SourcesEvent {
    /** Open [type]'s sign-in: the add the paywall interrupted carries on. */
    data class OpenSignIn(val type: MediaProviderType) : SourcesEvent
}

val ServerTypes = listOf(MediaProviderType.Jellyfin, MediaProviderType.Emby, MediaProviderType.Plex, MediaProviderType.Subsonic)

/** Settings > Sources: this device, a rescan and the media servers; each change starts a scan. */
@ViewModelKey(SourcesViewModel::class)
@ContributesIntoMap(AppScope::class)
class SourcesViewModel @Inject constructor(
    private val musicAccess: MusicAccessCoordinator,
    private val mediaSources: MediaSources,
    private val folderStore: ScannerFolderStore,
    importState: SongImportStateProvider,
    private val tryAddServer: TryAddServer,
    observeServerStreamingNeedsPro: ObserveServerStreamingNeedsPro,
    observeAddServerResumes: ObserveAddServerResumes,
    private val connectServer: ConnectServer,
    sourceState: SourceStateStore,
    private val forgetServer: ForgetServer,
    private val readServerAccount: ReadServerAccount,
    observeSongCounts: ObserveSongCounts,
    observeSourceReachability: ObserveSourceReachability,
    observeSourceUpdated: ObserveSourceUpdated,
    observeListingShortfalls: ObserveListingShortfalls,
    observeDeviceSkippedFiles: ObserveDeviceSkippedFiles,
    private val clearSkippedFiles: ClearSkippedFiles,
    private val serverNeedsLocalNetwork: ServerNeedsLocalNetwork,
) : ViewModel() {
    // Permissions aren't observable, so each resume re-reads them
    private val resumes = MutableStateFlow(0)

    private val imports: Flow<Imports> =
        combine(importState.songImportState, importState.providerImportStates, observeSongCounts(), combine(observeSourceReachability(), observeSourceUpdated(), observeListingShortfalls(), observeDeviceSkippedFiles(), ::Stored), ::Imports)

    val uiState: StateFlow<SourcesUiState> =
        combine(combine(mediaSources.enabledTypes, resumes, musicAccess.access) { types, _, access -> types to access }, folderStore.folders, imports, sourceState.observeLastMediaImportDate(), observeServerStreamingNeedsPro()) { (types, access), folders, imports, lastImport, needsPro ->
            val latest = imports.latest
            SourcesUiState(
                thisDevice = types.any { it.isLocal },
                musicAccess = access,
                usesAndroidProvider = MediaProviderType.MediaStore in types,
                folders = folders,
                scan = (latest as? SongImportState.ImportProgress)?.let { ScanProgress(it.message, it.progress?.asFloat()) },
                scanError = (latest as? SongImportState.ImportComplete)?.error,
                deviceStatus = sourceStatus(types.firstOrNull { it.isLocal }?.let(imports.byProvider::get)),
                deviceSongs = imports.songCounts?.filterKeys { it.isLocal }?.values?.sum(),
                deviceUpdated = imports.updated.filterKeys { it.isLocal }.values.filterNotNull().maxOrNull(),
                deviceSkippedFiles = imports.stored.deviceSkippedFiles,
                servers = ServerTypes.map { type ->
                    ServerSource(type, connected = type in types, status = sourceStatus(imports.byProvider[type], imports.reachability[type]), songs = imports.songCounts?.let { it[type] ?: 0 }, updated = imports.updated[type], listingShortfall = imports.shortfalls[type] ?: 0, account = if (type in types) readServerAccount(type) else null, needsLocalNetwork = type in types && serverNeedsLocalNetwork(type))
                },
                loaded = true,
                lastImport = lastImport,
                serverNeedsPro = needsPro,
            )
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), SourcesUiState())

    /** Re-reads the folders' access, which the This device card flags when a grant was revoked, and the servers' permission. */
    fun onResume() {
        folderStore.refresh()
        resumes.value++
    }

    fun onAccessChecked(granted: Boolean, showRationale: Boolean) = musicAccess.onChecked(granted, showRationale)

    fun onAccessResult(granted: Boolean, showRationale: Boolean) = musicAccess.onResult(granted, showRationale)

    fun onThisDeviceChange(enabled: Boolean) {
        if (enabled) {
            mediaSources.enable(MediaProviderType.Shuttle)
            mediaSources.scan()
        } else {
            mediaSources.enabledTypes.value.filter { it.isLocal }.forEach(mediaSources::disable)
        }
    }

    fun onRescan() = mediaSources.scan()

    /** Reads the files this device's import left unread again, in a rescan. */
    fun onRetrySkippedFiles() {
        clearSkippedFiles()
        mediaSources.scan()
    }

    /** The paywall a refused [onAddServer] opened closed with the add allowed: carry on with the type it was for. */
    val events: Flow<SourcesEvent> = observeAddServerResumes().map(SourcesEvent::OpenSignIn)

    /** Whether [type]'s sign-in may open: once the trial is over without Pro, the gate opens the paywall instead. */
    fun onAddServer(type: MediaProviderType): Boolean = tryAddServer(type)

    /** A server's sign-in dialog succeeded. */
    fun onServerConnected(type: MediaProviderType) = connectServer(type)

    /** Stops importing from [type]'s server, drops its music, and forgets its address and sign-in. */
    fun onRemoveServer(type: MediaProviderType) {
        mediaSources.disable(type)
        forgetServer(type)
    }

    /** The importer's latest state, each provider's own, the library's songs per provider, how each server's last import ended, when each source last updated, and each server's listing shortfall. */
    private data class Imports(
        val latest: SongImportState,
        val byProvider: Map<MediaProviderType, SongImportState>,
        val songCounts: Map<MediaProviderType, Int>?,
        val stored: Stored,
    ) {
        val reachability get() = stored.reachability
        val updated get() = stored.updated
        val shortfalls get() = stored.shortfalls
    }

    /** What each source's imports left in preferences: how the last one ended, when one last completed, the server's listing shortfall, and the files this device's left unread. */
    private data class Stored(
        val reachability: Map<MediaProviderType, SourceReachability?>,
        val updated: Map<MediaProviderType, Instant?>,
        val shortfalls: Map<MediaProviderType, Int>,
        val deviceSkippedFiles: Int,
    )
}
