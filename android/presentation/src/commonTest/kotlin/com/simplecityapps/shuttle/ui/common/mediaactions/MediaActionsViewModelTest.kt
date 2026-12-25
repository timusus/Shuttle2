package com.simplecityapps.shuttle.ui.common.mediaactions

import com.simplecityapps.createPlatformFeatures
import com.simplecityapps.createPlaylist
import com.simplecityapps.createSong
import com.simplecityapps.fakes.FakePlaylistRepository
import com.simplecityapps.fakes.FakeQueueOperations
import com.simplecityapps.fakes.FakeSongDownloader
import com.simplecityapps.fakes.FakeSortPreferences
import com.simplecityapps.fakes.TestMediaActions
import com.simplecityapps.fakes.fakeObserveCopyContext
import com.simplecityapps.mediaprovider.repository.playlists.PlaylistSortOrder
import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import com.simplecityapps.shuttle.settings.ObserveSetting
import com.simplecityapps.shuttle.settings.SettingsStore
import com.simplecityapps.shuttle.ui.actions.AvailableMediaActions
import com.simplecityapps.shuttle.ui.actions.MediaAction
import com.simplecityapps.shuttle.ui.actions.MediaActionMessage
import com.simplecityapps.shuttle.ui.actions.MediaActionResult
import com.simplecityapps.shuttle.ui.actions.MediaSelection
import com.simplecityapps.shuttle.ui.screens.library.playlists.ObserveOrderedPlaylists
import io.kotest.matchers.shouldBe
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class MediaActionsViewModelTest {

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private val playlistRepository = FakePlaylistRepository()
    private val actions = TestMediaActions(playlistRepository = playlistRepository)
    private val sortPreferences = FakeSortPreferences()

    @Test
    fun `the picker lists playlists in the order chosen on the Playlists tab`() = runTest {
        val older = createPlaylist(id = 1, name = "Zebra")
        val newer = createPlaylist(id = 2, name = "Apple")
        playlistRepository.setPlaylists(listOf(older, newer))
        sortPreferences.sortOrderPlaylistList = PlaylistSortOrder.Name
        val viewModel = viewModel()

        viewModel.onPlaylistPickerShown(true)
        advanceUntilIdle()

        viewModel.uiState.value.playlists shouldBe listOf(newer, older)
    }

    private fun TestScope.viewModel() = MediaActionsViewModel(
        actions.handler,
        AvailableMediaActions(actions.resolveSongs, FakeSongDownloader(), createPlatformFeatures(), FakeQueueOperations(), ObserveSetting(SettingsStore(InMemoryKeyValueStore())), fakeObserveCopyContext()),
        ObserveOrderedPlaylists(playlistRepository, sortPreferences),
        fakeObserveCopyContext(),
    ).also { viewModel -> backgroundScope.launch { viewModel.uiState.collect {} } }

    @Test
    fun `a dispatched action's result waits in the state until the screen consumes it`() = runTest {
        val viewModel = viewModel()

        viewModel.dispatch(MediaAction.AddToQueue(MediaSelection.Songs(createSong(id = 1))))
        advanceUntilIdle()

        val event = viewModel.uiState.value.events.single()
        event.value shouldBe MediaActionResult.Message(MediaActionMessage.AddedToQueue(1))

        viewModel.onEventHandled(event.id)
        advanceUntilIdle()

        viewModel.uiState.value.events shouldBe emptyList()
    }

    @Test
    fun `a dispatched action's own result is handed to its caller None included`() = runTest {
        val viewModel = viewModel()
        val results = mutableListOf<MediaActionResult>()

        viewModel.dispatch(MediaAction.AddToQueue(MediaSelection.Songs(createSong(id = 1)))) { results += it }
        viewModel.dispatch(MediaAction.Play(MediaSelection.Songs(createSong(id = 2)))) { results += it }
        advanceUntilIdle()

        results shouldBe listOf(MediaActionResult.Message(MediaActionMessage.AddedToQueue(1)), MediaActionResult.None)
    }

    @Test
    fun `playlists are offered only while the picker shows`() = runTest {
        val playlist = createPlaylist(id = 3)
        playlistRepository.setPlaylists(listOf(playlist))
        val viewModel = viewModel()
        advanceUntilIdle()
        viewModel.uiState.value.playlists shouldBe emptyList()

        viewModel.onPlaylistPickerShown(true)
        advanceUntilIdle()
        viewModel.uiState.value.playlists shouldBe listOf(playlist)

        viewModel.onPlaylistPickerShown(false)
        advanceUntilIdle()
        viewModel.uiState.value.playlists shouldBe emptyList()
    }
}
