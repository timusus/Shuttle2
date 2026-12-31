package com.simplecityapps.shuttle.ui.screens.library.albums

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.simplecityapps.mediaprovider.SongImportState
import com.simplecityapps.mediaprovider.SongImportStateProvider
import com.simplecityapps.mediaprovider.repository.albums.comparator
import com.simplecityapps.mediaprovider.repository.songs.SongRepository
import com.simplecityapps.mediaprovider.repository.songs.observeJapaneseNames
import com.simplecityapps.shuttle.di.IoDispatcher
import com.simplecityapps.shuttle.model.Album
import com.simplecityapps.shuttle.model.AlbumGroupKey
import com.simplecityapps.shuttle.sorting.AlbumSortOrder
import com.simplecityapps.shuttle.sorting.albumLetterIndex
import com.simplecityapps.shuttle.ui.actions.LoadSongs
import com.simplecityapps.shuttle.ui.actions.ObserveAlbums
import com.simplecityapps.shuttle.ui.actions.ShuffleAlbums
import com.simplecityapps.shuttle.ui.common.PendingEvents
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
import kotlin.random.Random
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@ViewModelKey(AlbumListViewModel::class)
@ContributesIntoMap(AppScope::class)
class AlbumListViewModel @Inject constructor(
    observeAlbums: ObserveAlbums,
    songRepository: SongRepository,
    private val loadSongs: LoadSongs,
    private val shuffleAlbums: ShuffleAlbums,
    readSetting: ReadLibraryViewSetting,
    private val saveSetting: SaveLibraryViewSetting,
    mediaImportObserver: SongImportStateProvider,
    private val random: Random,
    @IoDispatcher ioDispatcher: CoroutineDispatcher,
) : ViewModel() {

    private val selectionState = SelectionState<AlbumGroupKey>()
    private val events = PendingEvents<AlbumListEvent>()

    private val _sortOrder = MutableStateFlow(readSetting(LibraryViewSetting.AlbumSort))
    private val _viewMode = MutableStateFlow(readSetting(LibraryViewSetting.AlbumViewMode))

    // Not persisted: a fresh app process starts with a new shuffle even if Random remains the
    // selected sort order. Only reassigned when the user (re)selects Random, so library
    // re-emissions (scans, play counts) while on this screen don't reshuffle the list.
    private val _randomSeed = MutableStateFlow(random.nextLong())

    private val sortedAlbums = combine(
        observeAlbums(),
        _sortOrder,
        _randomSeed,
        songRepository.observeJapaneseNames(),
    ) { albums, sortOrder, randomSeed, names ->
        val sorted = albums.sortedWith(sortOrder.comparator(randomSeed, names))
        IndexedList(sorted, sortOrder, albumLetterIndex(sorted, sortOrder, names))
    }.flowOn(ioDispatcher)
        .onEach { sorted -> selectionState.retain(sorted.items.mapNotNullTo(HashSet()) { it.groupKey }) }

    // One combine over sortedAlbums: a second collector of the cold flow would sort the library twice.
    private val sortedWithSelection = combine(sortedAlbums, selectionState.selectedItems) { sorted, selectedKeys ->
        sorted to if (selectedKeys.isEmpty()) emptySet() else sorted.items.filter { it.groupKey in selectedKeys }.toSet()
    }

    val uiState: StateFlow<AlbumListUiState> = combine(
        sortedWithSelection,
        mediaImportObserver.songImportState,
        _viewMode,
        events.flow,
    ) { (sorted, selectedAlbums), songImportState, viewMode, events ->
        val sortedAlbums = sorted.items
        AlbumListUiState(
            albums = sortedAlbums,
            selectedAlbums = selectedAlbums,
            viewMode = viewMode,
            sortOrder = sorted.sortOrder,
            letterIndex = sorted.letterIndex,
            loadingState = when {
                songImportState is SongImportState.ImportProgress -> AlbumListUiState.LoadingState.Scanning
                sortedAlbums.isEmpty() -> AlbumListUiState.LoadingState.Empty
                else -> AlbumListUiState.LoadingState.Ready
            },
            scanProgress = (songImportState as? SongImportState.ImportProgress)?.progress,
            events = events,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        // The saved layout, so a loading skeleton matches the grid or list that replaces it.
        initialValue = AlbumListUiState(viewMode = _viewMode.value, sortOrder = _sortOrder.value),
    )

    fun onAlbumClick(album: Album) {
        album.groupKey?.let(selectionState::toggle)
    }

    fun onAlbumLongClick(album: Album) {
        album.groupKey?.let(selectionState::toggle)
    }

    fun onShuffle() {
        viewModelScope.launch {
            // ShuffleAlbums groups songs by albumGroupKey without reordering within a group, so
            // each album's songs must already be in track order before it shuffles the album order.
            val allSongs = loadSongs()
                .sortedWith(compareBy({ it.albumGroupKey.key }, { it.albumGroupKey.albumArtistGroupKey?.key }, { it.disc }, { it.track }))
            val result = shuffleAlbums(allSongs)
            if (result is ShuffleAlbums.Result.Failure) events.post(AlbumListEvent.ShuffleFailed(result.message))
        }
    }

    fun onEventHandled(id: Long) = events.consume(id)

    fun setSortOrder(sortOrder: AlbumSortOrder) {
        saveSetting(LibraryViewSetting.AlbumSort, sortOrder)
        if (sortOrder == AlbumSortOrder.Random) {
            _randomSeed.value = random.nextLong()
        }
        _sortOrder.value = sortOrder
    }

    fun setViewMode(mode: ViewMode) {
        saveSetting(LibraryViewSetting.AlbumViewMode, mode)
        _viewMode.value = mode
    }

    fun clearSelection() {
        selectionState.clear()
    }
}
