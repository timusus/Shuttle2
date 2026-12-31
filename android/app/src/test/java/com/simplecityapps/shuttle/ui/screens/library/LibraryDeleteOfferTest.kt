package com.simplecityapps.shuttle.ui.screens.library

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import com.simplecityapps.createAlbum
import com.simplecityapps.createPlatformFeatures
import com.simplecityapps.createSong
import com.simplecityapps.fakes.FakeCopyAvailabilitySource
import com.simplecityapps.fakes.FakeCopyPreferencesStore
import com.simplecityapps.fakes.FakeQueueOperations
import com.simplecityapps.fakes.FakeSongDownloader
import com.simplecityapps.fakes.FakeSongRepository
import com.simplecityapps.fakes.TestMediaActions
import com.simplecityapps.fakes.fakeObserveCopyContext
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import com.simplecityapps.shuttle.settings.ObserveSetting
import com.simplecityapps.shuttle.settings.SettingsStore
import com.simplecityapps.shuttle.ui.actions.AvailableMediaActions
import com.simplecityapps.shuttle.ui.actions.MediaActionType
import com.simplecityapps.shuttle.ui.actions.MediaSelection
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LibraryDeleteOfferTest {

    @get:Rule
    val rule = createComposeRule()

    // Lower case, as a song's album group key is normalised and the album factory's isn't
    private val local = MediaSelection.Albums(createAlbum(name = "local"))
    private val server = MediaSelection.Albums(createAlbum(name = "server", mediaProviders = listOf(MediaProviderType.Jellyfin)))

    private var selection by mutableStateOf(local)
    private var canDelete: Boolean? = null

    private fun show(availableActions: (MediaSelection) -> Flow<List<MediaActionType>>) {
        rule.setContent { canDelete = rememberCanDelete(selection, availableActions) }
    }

    private fun select(next: MediaSelection.Albums) {
        selection = next
        rule.waitForIdle()
    }

    @Test
    fun `delete is offered for local albums and not for one with a server song`() {
        val songs = FakeSongRepository().apply {
            applyQueryPredicates = true
            setSongs(
                listOf(
                    createSong(id = 1, album = "local"),
                    createSong(id = 2, album = "server", mediaProvider = MediaProviderType.Jellyfin, path = "jellyfin://2"),
                ),
            )
        }
        val available = AvailableMediaActions(
            TestMediaActions(songs).resolveSongs,
            FakeSongDownloader(),
            createPlatformFeatures(),
            FakeQueueOperations(),
            ObserveSetting(SettingsStore(InMemoryKeyValueStore())),
            fakeObserveCopyContext(FakeCopyPreferencesStore(), FakeCopyAvailabilitySource()),
        )
        show { available(it) }

        rule.waitForIdle()
        canDelete shouldBe true

        select(server)
        canDelete shouldBe false
    }

    @Test
    fun `one selection's answer is never shown for the next`() {
        val answers = mapOf(local to MutableSharedFlow<List<MediaActionType>>(replay = 1), server to MutableSharedFlow(replay = 1))
        answers.getValue(local).tryEmit(listOf(MediaActionType.Delete))
        show { answers.getValue(it as MediaSelection.Albums) }
        rule.waitForIdle()
        canDelete shouldBe true

        // The next selection hasn't answered yet
        select(server)
        canDelete shouldBe false
    }
}
