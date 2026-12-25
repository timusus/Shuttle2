package com.simplecityapps.shuttle.ui.common.mediaactions

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.simplecityapps.createAlbum
import com.simplecityapps.createAlbumArtist
import com.simplecityapps.createPlaylist
import com.simplecityapps.createSong
import com.simplecityapps.fakes.FakeSortPreferences
import com.simplecityapps.fakes.fakeObserveCopyContext
import com.simplecityapps.mediaprovider.repository.playlists.PlaylistRepository
import com.simplecityapps.shuttle.designsystem.component.ArtworkPlaceholder
import com.simplecityapps.shuttle.designsystem.component.S2Action
import com.simplecityapps.shuttle.designsystem.theme.S2Theme
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.ui.actions.AvailableMediaActions
import com.simplecityapps.shuttle.ui.actions.MediaAction
import com.simplecityapps.shuttle.ui.actions.MediaActionHandler
import com.simplecityapps.shuttle.ui.actions.MediaActionMessage
import com.simplecityapps.shuttle.ui.actions.MediaActionResult
import com.simplecityapps.shuttle.ui.actions.MediaActionType
import com.simplecityapps.shuttle.ui.actions.MediaSelection
import com.simplecityapps.shuttle.ui.screens.library.playlists.ObserveOrderedPlaylists
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The shared actions sheet and playlist picker every destination, and the player, hosts. */
@RunWith(RobolectricTestRunner::class)
class MediaActionsHostTest {
    @get:Rule
    val rule = createComposeRule()

    private val handled = mutableListOf<MediaAction>()
    private val song = createSong(name = "Phase Garden")
    private val roadTrip = createPlaylist(name = "Road trip")
    private var state: MediaActionsState? = null

    private fun setContent(target: MediaActionsTarget) {
        val handler = mockk<MediaActionHandler>()
        coEvery { handler.handle(any()) } answers {
            val action = firstArg<MediaAction>()
            handled += action
            if (action is MediaAction.Delete && !action.confirmed) {
                MediaActionResult.ConfirmationRequired(MediaActionMessage.ConfirmDelete(song.name, 1), action.copy(confirmed = true))
            } else {
                MediaActionResult.None
            }
        }
        val available = mockk<AvailableMediaActions>()
        every { available(any()) } returns flowOf(MediaActionType.entries - MediaActionType.PlayAfterWork - MediaActionType.PlayFrom)
        val playlistRepository = mockk<PlaylistRepository>()
        every { playlistRepository.getPlaylists(any()) } returns flowOf(listOf(roadTrip))
        val viewModel = MediaActionsViewModel(handler, available, ObserveOrderedPlaylists(playlistRepository, FakeSortPreferences()), fakeObserveCopyContext())
        rule.setContent {
            S2Theme {
                MediaActionsHost(onNavigate = {}, viewModel = viewModel, appGraphAvailable = false) { actions ->
                    state = actions
                }
            }
        }
        rule.runOnUiThread { state!!.showActions(target) }
        rule.waitForIdle()
    }

    private fun target(
        onlyTypes: Set<MediaActionType>? = null,
        leadingActions: List<S2Action> = emptyList(),
        song: Song = this.song,
    ) = MediaActionsTarget(
        title = "Phase Garden",
        subtitle = "Juniper Static",
        selection = MediaSelection.Songs(song),
        placeholder = ArtworkPlaceholder.Song,
        leadingActions = leadingActions,
        onlyTypes = onlyTypes,
    )

    @Test
    fun `a menu for one song, album or artist takes its cover from the selection`() {
        val album = createAlbum()
        val artist = createAlbumArtist()

        MediaSelection.Songs(song).coverModel shouldBe song
        MediaSelection.Albums(album).coverModel shouldBe album
        MediaSelection.AlbumArtists(artist).coverModel shouldBe artist
        MediaSelection.Songs(listOf(song, song.copy(id = 2))).coverModel shouldBe null
        MediaSelection.Playlists(roadTrip).coverModel shouldBe null
    }

    @Test
    fun `the sheet lists every available action`() {
        setContent(target())
        rule.onNodeWithText("Shuffle").assertIsDisplayed()
        rule.onNodeWithText("Start radio").assertIsDisplayed()
    }

    @Test
    fun `a song with copies in several sources says how many in the header`() {
        val emby = createSong(id = 2, mediaProvider = MediaProviderType.Emby)
        setContent(target(song = song.copy(copies = listOf(song, emby))))

        rule.onNodeWithText("Juniper Static · 2 sources").assertIsDisplayed()
    }

    @Test
    fun `a song with one copy keeps its plain header`() {
        setContent(target())

        rule.onNodeWithText("Juniper Static").assertIsDisplayed()
    }

    @Test
    fun `onlyTypes drops the actions a screen does not offer`() {
        setContent(target(onlyTypes = setOf(MediaActionType.GoToAlbum)))
        rule.onNodeWithText("Go to album").assertIsDisplayed()
        rule.onNodeWithText("Shuffle").assertDoesNotExist()
    }

    @Test
    fun `a leading action runs the screen's own callback`() {
        var removed = 0
        setContent(target(onlyTypes = emptySet(), leadingActions = listOf(S2Action("Remove from queue", { removed++ }, Icons.Rounded.Close))))
        rule.onNodeWithText("Remove from queue").performClick()
        removed shouldBe 1
    }

    @Test
    fun `Add to Playlist opens the picker with New playlist first, then the playlists`() {
        setContent(target(onlyTypes = setOf(MediaActionType.AddToPlaylist)))
        rule.onNodeWithText("Add to playlist").performClick()
        rule.waitForIdle()

        rule.onNodeWithText("New playlist").assertIsDisplayed()
        rule.onNodeWithText("Road trip").performClick()
        rule.waitForIdle()

        handled shouldBe listOf(MediaAction.AddToPlaylist(MediaSelection.Songs(song), roadTrip))
    }

    @Test
    fun `confirming a Delete sends it again, confirmed`() {
        setContent(target(onlyTypes = setOf(MediaActionType.Delete)))
        rule.onNodeWithText("Delete from device").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("'Phase Garden' will be permanently deleted").assertIsDisplayed()

        rule.onAllNodesWithText("Delete").onLast().performClick()
        rule.waitForIdle()

        val selection = MediaSelection.Songs(song)
        handled shouldBe listOf(MediaAction.Delete(selection), MediaAction.Delete(selection, confirmed = true))
        rule.onNodeWithText("'Phase Garden' will be permanently deleted").assertDoesNotExist()
    }

    @Test
    fun `cancelling a Delete confirmation sends nothing more`() {
        setContent(target(onlyTypes = setOf(MediaActionType.Delete)))
        rule.onNodeWithText("Delete from device").performClick()
        rule.waitForIdle()

        rule.onNodeWithText("Cancel").performClick()
        rule.waitForIdle()

        handled shouldBe listOf(MediaAction.Delete(MediaSelection.Songs(song)))
        rule.onNodeWithText("'Phase Garden' will be permanently deleted").assertDoesNotExist()
    }
}
