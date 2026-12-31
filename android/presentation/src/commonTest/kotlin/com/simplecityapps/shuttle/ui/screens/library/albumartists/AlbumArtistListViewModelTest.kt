package com.simplecityapps.shuttle.ui.screens.library.albumartists

import com.simplecityapps.createAlbumArtist
import com.simplecityapps.fakes.FakeAlbumArtistRepository
import com.simplecityapps.fakes.FakeOfflineSongs
import com.simplecityapps.fakes.FakeSongImportStateProvider
import com.simplecityapps.fakes.FakeSongRepository
import com.simplecityapps.fakes.FakeSortPreferences
import com.simplecityapps.fakes.fakeLibraryViewPreferences
import com.simplecityapps.mediaprovider.Progress
import com.simplecityapps.mediaprovider.SongImportState
import com.simplecityapps.shuttle.model.AlbumArtistGroupKey
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import com.simplecityapps.shuttle.settings.ArtistSettings
import com.simplecityapps.shuttle.settings.ObserveSetting
import com.simplecityapps.shuttle.settings.SaveSetting
import com.simplecityapps.shuttle.settings.SettingsStore
import com.simplecityapps.shuttle.sorting.AlbumArtistSortOrder
import com.simplecityapps.shuttle.ui.actions.ObserveArtists
import com.simplecityapps.shuttle.ui.screens.library.ReadLibraryViewSetting
import com.simplecityapps.shuttle.ui.screens.library.SaveLibraryViewSetting
import com.simplecityapps.shuttle.ui.screens.library.ViewMode
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

class AlbumArtistListViewModelTest {

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private val repository = FakeAlbumArtistRepository()
    private val sortPreferences = FakeSortPreferences()
    private val preferences = fakeLibraryViewPreferences(sort = sortPreferences)
    private val settingsStore = SettingsStore(InMemoryKeyValueStore())

    private val importState = FakeSongImportStateProvider()

    private fun viewModel() = AlbumArtistListViewModel(
        observeArtists = ObserveArtists(repository, FakeOfflineSongs().groups(FakeSongRepository())),
        songRepository = FakeSongRepository(),
        observeSetting = ObserveSetting(settingsStore),
        readSetting = ReadLibraryViewSetting(preferences),
        saveSetting = SaveLibraryViewSetting(preferences),
        mediaImportObserver = importState,
        ioDispatcher = UnconfinedTestDispatcher(),
    )

    @Test
    fun `choosing the compact grid shows it and the next visit starts in it`() = runTest {
        val viewModel = viewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }

        viewModel.setViewMode(ViewMode.CompactGrid)
        advanceUntilIdle()

        viewModel.uiState.value.viewMode shouldBe ViewMode.CompactGrid
        viewModel().uiState.value.viewMode shouldBe ViewMode.CompactGrid
    }

    @Test
    fun `the list holds album artists only until the setting adds those only credited on others' albums`() = runTest {
        repository.applyQueryPredicates = true
        repository.setAlbumArtists(
            listOf(
                createAlbumArtist(name = "Calvin Harris", albumCount = 1),
                createAlbumArtist(name = "Rihanna", albumCount = 0),
            )
        )
        val viewModel = viewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.uiState.value.albumArtists.map { it.name } shouldBe listOf("Calvin Harris")

        SaveSetting(settingsStore)(ArtistSettings.ShowCreditedArtists, true)
        advanceUntilIdle()

        viewModel.uiState.value.albumArtists.map { it.name } shouldBe listOf("Calvin Harris", "Rihanna")
    }

    @Test
    fun `Various Artists is never listed so a library of compilations alone is empty`() = runTest {
        repository.applyQueryPredicates = true
        repository.setAlbumArtists(listOf(createAlbumArtist(name = "VARIOUS ARTISTS", groupKey = AlbumArtistGroupKey("various artists"))))
        val viewModel = viewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }

        for (showCredited in listOf(false, true)) {
            SaveSetting(settingsStore)(ArtistSettings.ShowCreditedArtists, showCredited)
            advanceUntilIdle()

            viewModel.uiState.value.albumArtists shouldBe emptyList()
            viewModel.uiState.value.loadingState shouldBe AlbumArtistListUiState.LoadingState.Empty
        }
    }

    @Test
    fun `artists list by name with a letter index until another sort is chosen`() = runTest {
        repository.setAlbumArtists(
            listOf(
                createAlbumArtist(name = "Beta", albumCount = 5),
                createAlbumArtist(name = "Alpha", albumCount = 1),
                createAlbumArtist(name = "Gamma", albumCount = 3),
            )
        )
        val viewModel = viewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.uiState.value.albumArtists.map { it.name } shouldBe listOf("Alpha", "Beta", "Gamma")
        viewModel.uiState.value.letterIndex shouldNotBe null
    }

    @Test
    fun `sorting by album count lists the most albums first drops the letter index and saves the choice`() = runTest {
        repository.setAlbumArtists(
            listOf(
                createAlbumArtist(name = "Beta", albumCount = 5),
                createAlbumArtist(name = "Alpha", albumCount = 1),
                createAlbumArtist(name = "Gamma", albumCount = 3),
                createAlbumArtist(name = "Delta", albumCount = 3),
            )
        )
        val viewModel = viewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }

        viewModel.setSortOrder(AlbumArtistSortOrder.AlbumCount)
        advanceUntilIdle()

        viewModel.uiState.value.albumArtists.map { it.name } shouldBe listOf("Beta", "Delta", "Gamma", "Alpha")
        viewModel.uiState.value.sortOrder shouldBe AlbumArtistSortOrder.AlbumCount
        viewModel.uiState.value.letterIndex shouldBe null
        sortPreferences.sortOrderArtistList shouldBe AlbumArtistSortOrder.AlbumCount
    }

    @Test
    fun `a saved sort order is the one the list starts in`() = runTest {
        sortPreferences.sortOrderArtistList = AlbumArtistSortOrder.PlayCount

        val viewModel = viewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.uiState.value.sortOrder shouldBe AlbumArtistSortOrder.PlayCount
    }

    @Test
    fun `a selected artist stays selected once when their play count changes`() = runTest {
        repository.setAlbumArtists(listOf(createAlbumArtist(name = "Played")))
        val viewModel = viewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()
        viewModel.onArtistLongClick(viewModel.uiState.value.albumArtists.single())

        val played = createAlbumArtist(name = "Played", playCount = 1)
        repository.setAlbumArtists(listOf(played))
        advanceUntilIdle()

        viewModel.uiState.value.selectedArtists shouldBe setOf(played)

        viewModel.onArtistClick(played)
        advanceUntilIdle()

        viewModel.uiState.value.selectedArtists shouldBe emptySet()
    }

    @Test
    fun `an artist who leaves the library leaves the selection for good`() = runTest {
        val kept = createAlbumArtist(name = "Kept")
        val removed = createAlbumArtist(name = "Removed")
        repository.setAlbumArtists(listOf(kept, removed))
        val viewModel = viewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()
        viewModel.onArtistLongClick(kept)
        viewModel.onArtistClick(removed)

        repository.setAlbumArtists(listOf(kept))
        advanceUntilIdle()

        viewModel.uiState.value.selectedArtists shouldBe setOf(kept)

        repository.setAlbumArtists(listOf(kept, removed))
        advanceUntilIdle()

        viewModel.uiState.value.selectedArtists shouldBe setOf(kept)
    }

    @Test
    fun `an import in progress keeps the artists already imported`() = runTest {
        repository.setAlbumArtists(listOf(createAlbumArtist(name = "Kept")))
        importState.setState(SongImportState.ImportProgress(MediaProviderType.Jellyfin, null, Progress(1, 4)))
        val viewModel = viewModel()
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        viewModel.uiState.value.loadingState shouldBe AlbumArtistListUiState.LoadingState.Scanning
        viewModel.uiState.value.scanProgress shouldBe Progress(1, 4)
        viewModel.uiState.value.albumArtists.map { it.name } shouldBe listOf("Kept")
    }
}
