package com.simplecityapps.shuttle.ui.screens.sources

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.simplecityapps.shuttle.ui.common.PendingEvent
import com.simplecityapps.shuttle.ui.common.PendingEvents
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class FolderRulesUiState(
    val folders: FolderLists = FolderLists(),
    val events: List<PendingEvent<FolderRulesEvent>> = emptyList(),
)

sealed interface FolderRulesEvent {
    /** An exclude needs a folder on this device's storage, which the picked one isn't. */
    data object FolderNotOnDevice : FolderRulesEvent
}

/** Each change starts a scan, so the library follows the rules straight away. */
@ViewModelKey(FolderRulesViewModel::class)
@ContributesIntoMap(AppScope::class)
class FolderRulesViewModel @Inject constructor(
    private val mediaSources: MediaSources,
    private val folderStore: ScannerFolderStore,
) : ViewModel() {
    private val events = PendingEvents<FolderRulesEvent>()

    val uiState: StateFlow<FolderRulesUiState> =
        combine(folderStore.folders, events.flow) { folders, events -> FolderRulesUiState(folders, events) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), FolderRulesUiState())

    /** Re-reads each folder's access, for a grant revoked while the screen was away. */
    fun onResume() = folderStore.refresh()

    /** The folder picker's result: null when it was cancelled. */
    fun onFolderPicked(kind: FolderKind, treeUri: String?) = addFolder(kind, treeUri, missingUri = null)

    /** The folder picker's result for the folder at [missingUri], which can't be found: the picked one takes its place. */
    fun onMissingFolderPicked(kind: FolderKind, treeUri: String?, missingUri: String) = addFolder(kind, treeUri, missingUri)

    private fun addFolder(kind: FolderKind, treeUri: String?, missingUri: String?) {
        if (treeUri == null) return
        if (folderStore.add(kind, treeUri)) {
            if (missingUri != null && missingUri != treeUri) {
                val folders = folderStore.folders.value
                val listed = if (kind == FolderKind.Extra) folders.extras else folders.includes
                listed.firstOrNull { it.uri == missingUri }?.let { folderStore.remove(kind, it) }
            }
            mediaSources.scan(foldersChanged = true)
        } else {
            events.post(FolderRulesEvent.FolderNotOnDevice)
        }
    }

    fun onRemoveFolder(kind: FolderKind, folder: SourceFolder) {
        folderStore.remove(kind, folder)
        mediaSources.scan(foldersChanged = true)
    }

    fun onEventHandled(id: Long) = events.consume(id)
}
