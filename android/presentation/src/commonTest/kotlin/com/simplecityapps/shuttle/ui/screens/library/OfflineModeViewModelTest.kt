package com.simplecityapps.shuttle.ui.screens.library

import com.simplecityapps.fakes.FakeMediaSources
import com.simplecityapps.fakes.FakeOfflineSongs
import com.simplecityapps.shuttle.model.MediaProviderType
import io.kotest.matchers.shouldBe
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class OfflineModeViewModelTest {
    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private val offline = FakeOfflineSongs()
    private val sources = FakeMediaSources(MediaProviderType.Jellyfin)

    @Test
    fun `toggling flips Offline mode on and back off`() = runTest {
        val viewModel = OfflineModeViewModel(offline.modeSource, sources)
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()
        viewModel.uiState.value.enabled shouldBe false

        viewModel.toggle()
        advanceUntilIdle()
        viewModel.uiState.value.enabled shouldBe true
        offline.offlineMode.value shouldBe true

        viewModel.toggle()
        advanceUntilIdle()
        viewModel.uiState.value.enabled shouldBe false
    }

    @Test
    fun `reflects the mode being changed elsewhere`() = runTest {
        val viewModel = OfflineModeViewModel(offline.modeSource, sources)
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()

        offline.offlineMode.value = true
        advanceUntilIdle()

        viewModel.uiState.value.enabled shouldBe true
    }

    @Test
    fun `the control is available only while a server source is enabled`() = runTest {
        val local = FakeMediaSources(MediaProviderType.Shuttle, MediaProviderType.MediaStore)
        val viewModel = OfflineModeViewModel(offline.modeSource, local)
        backgroundScope.launch { viewModel.uiState.collect {} }
        advanceUntilIdle()
        viewModel.uiState.value.available shouldBe false

        local.enable(MediaProviderType.Plex)
        advanceUntilIdle()
        viewModel.uiState.value.available shouldBe true

        local.disable(MediaProviderType.Plex)
        advanceUntilIdle()
        viewModel.uiState.value.available shouldBe false
    }
}
