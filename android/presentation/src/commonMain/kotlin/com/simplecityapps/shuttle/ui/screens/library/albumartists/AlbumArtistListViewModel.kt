package com.simplecityapps.shuttle.ui.screens.library.albumartists

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.simplecityapps.mediaprovider.Progress
import com.simplecityapps.mediaprovider.SongImportState
import com.simplecityapps.mediaprovider.SongImportStateProvider
import com.simplecityapps.mediaprovider.repository.artists.AlbumArtistQuery
import com.simplecityapps.mediaprovider.repository.artists.comparator
import com.simplecityapps.mediaprovider.repository.songs.SongRepository
import com.simplecityapps.mediaprovider.repository.songs.observeJapaneseNames
import com.simplecityapps.shuttle.di.IoDispatcher
import com.simplecityapps.shuttle.model.AlbumArtist
import com.simplecityapps.shuttle.model.AlbumArtistGroupKey
import com.simplecityapps.shuttle.model.AlbumIdentityRule
import com.simplecityapps.shuttle.settings.ArtistSettings
import com.simplecityapps.shuttle.settings.ObserveSetting
import com.simplecityapps.shuttle.sorting.AlbumArtistSortOrder
import com.simplecityapps.shuttle.sorting.LetterSection
import com.simplecityapps.shuttle.sorting.albumArtistLetterIndex
import com.simplecityapps.shuttle.ui.actions.ObserveArtists
import com.simplecityapps.shuttle.ui.common.SelectionState
import com.simplecityapps.shuttle.ui.screens.library.IndexedList
import com.simplecityapps.shuttle.ui.screens.library.LibraryViewSetting
import com.simplecityapps.shuttle.ui.screens.library.ReadLibraryViewSetting
import com.simplecityapps.shuttle.ui.screens.library.SaveLibraryViewSetting
import com.simplecityapps.shuttle.ui.screens.library.ViewMode
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metro.Inject
import dev.zacsweers.metrox.viewmodel.ViewModelKey
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn

data class AlbumArtistListUiState(
    val albumArtists: List<AlbumArtist> = emptyList(),
    val selectedArtists: Set<AlbumArtist> = emptySet(),
    val viewMode: ViewMode = ViewMode.List,
    val sortOrder: AlbumArtistSortOrder = AlbumArtistSortOrder.Default,
    val loadingState: LoadingState = LoadingState.Loading,
    val scanProgress: Progress? = null,
    /** The artists' letter sections for a name-first sort ([albumArtistLetterIndex]); null for any other sort. */
    val letterIndex: List<LetterSection>? = null,
) {
    /** [Scanning] while an import runs; the list still carries what's already imported, for a screen that keeps showing it. */
    enum class LoadingState { Loading, Scanning, Ready, Empty }

    val isSelecting: Boolean get() = selectedArtists.isNotEmpty()
}

@ViewModelKey(AlbumArtistListViewModel::class)
@ContributesIntoMap(AppScope::class)
class AlbumArtistListViewModel @Inject constructor(
    observeArtists: ObserveArtists,
    songRepository: SongRepository,
    observeSetting: ObserveSetting,
    readSetting: ReadLibraryViewSetting,
    private val saveSetting: SaveLibraryViewSetting,
    mediaImportObserver: SongImportStateProvider,
    @IoDispatcher ioDispatcher: CoroutineDispatcher,
) : ViewModel() {

    private val selectionState = SelectionState<AlbumArtistGroupKey>()

    private val _viewMode = MutableStateFlow(readSetting(LibraryViewSetting.ArtistViewMode))

    private val _sortOrder = MutableStateFlow(readSetting(LibraryViewSetting.ArtistSort))

    // Re-sorted only when the library or sort changes, not on every import progress tick.
    @OptIn(ExperimentalCoroutinesApi::class)
    private val artists = observeSetting(ArtistSettings.ShowCreditedArtists)
        .distinctUntilChanged()
        .flatMapLatest { showCredited -> observeArtists(if (showCredited) AlbumArtistQuery.Credited() else AlbumArtistQuery.All()) }
        // Credited is also what search finds, so Various Artists is dropped from the list here
        .map { artists -> artists.filterNot { it.groupKey == AlbumIdentityRule.VARIOUS_ARTISTS_GROUP_KEY } }

    private val sortedArtists = combine(artists, _sortOrder, songRepository.observeJapaneseNames()) { albumArtists, sortOrder, names ->
        val sorted = albumArtists.sortedWith(sortOrder.comparator(names))
        IndexedList(sorted, sortOrder, albumArtistLetterIndex(sorted, sortOrder, names))
    }.flowOn(ioDispatcher)
        .onEach { sorted -> selectionState.retain(sorted.items.mapTo(HashSet()) { it.groupKey }) }

    // One combine over sortedArtists: a second collector of the cold flow would sort the library twice.
    private val sortedWithSelection = combine(sortedArtists, selectionState.selectedItems) { sorted, selectedKeys ->
        sorted to if (selectedKeys.isEmpty()) emptySet() else sorted.items.filter { it.groupKey in selectedKeys }.toSet()
    }

    val uiState: StateFlow<AlbumArtistListUiState> = combine(
        sortedWithSelection,
        mediaImportObserver.songImportState,
        _viewMode,
    ) { (sorted, selectedArtists), songImportState, viewMode ->
        val albumArtists = sorted.items
        AlbumArtistListUiState(
            albumArtists = albumArtists,
            sortOrder = sorted.sortOrder,
            letterIndex = sorted.letterIndex,
            selectedArtists = selectedArtists,
            viewMode = viewMode,
            loadingState = when {
                songImportState is SongImportState.ImportProgress -> AlbumArtistListUiState.LoadingState.Scanning
                albumArtists.isEmpty() -> AlbumArtistListUiState.LoadingState.Empty
                else -> AlbumArtistListUiState.LoadingState.Ready
            },
            scanProgress = (songImportState as? SongImportState.ImportProgress)?.progress,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        // The saved layout, so a loading skeleton matches the grid or list that replaces it.
        initialValue = AlbumArtistListUiState(viewMode = _viewMode.value, sortOrder = _sortOrder.value),
    )

    fun onArtistClick(albumArtist: AlbumArtist) {
        selectionState.toggle(albumArtist.groupKey)
    }

    fun onArtistLongClick(albumArtist: AlbumArtist) {
        selectionState.toggle(albumArtist.groupKey)
    }

    fun setSortOrder(sortOrder: AlbumArtistSortOrder) {
        saveSetting(LibraryViewSetting.ArtistSort, sortOrder)
        _sortOrder.value = sortOrder
    }

    fun setViewMode(mode: ViewMode) {
        saveSetting(LibraryViewSetting.ArtistViewMode, mode)
        _viewMode.value = mode
    }

    fun clearSelection() {
        selectionState.clear()
    }
}
