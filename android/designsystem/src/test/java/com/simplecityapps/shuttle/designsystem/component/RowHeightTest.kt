package com.simplecityapps.shuttle.designsystem.component

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.simplecityapps.shuttle.designsystem.theme.S2Theme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h800dp-mdpi")
class RowHeightTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val row = Modifier.width(360.dp).testTag("row")

    private val art: @Composable () -> Unit = { Artwork(ArtworkPlaceholder.Song, size = ArtworkSize.Small) }

    /** The row's height in dp: the density is 1, so a pixel is a dp. */
    private fun heightOf(fontScale: Float = 1f, content: @Composable () -> Unit): Int {
        composeTestRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
                S2Theme { content() }
            }
        }
        return composeTestRule.onNodeWithTag("row").fetchSemanticsNode().size.height
    }

    @Test
    fun `a song row is 60dp`() {
        assertEquals(60, heightOf { SongRow("Title", "Artist", onClick = {}, modifier = row, artwork = art, duration = "3:42", onMore = {}) })
    }

    @Test
    fun `an album row is 60dp`() {
        assertEquals(60, heightOf { AlbumRow("Album", "Artist", onClick = {}, modifier = row, artwork = art, meta = "1999", onMore = {}) })
    }

    @Test
    fun `an artist row is 60dp`() {
        assertEquals(60, heightOf { ArtistRow("Artist", onClick = {}, modifier = row, summary = "3 albums", artwork = art, onMore = {}) })
    }

    @Test
    fun `a genre row is 60dp`() {
        assertEquals(60, heightOf { GenreRow("Genre", onClick = {}, modifier = row, songCount = "3 songs", artwork = art, onMore = {}) })
    }

    @Test
    fun `a playlist row is 60dp`() {
        assertEquals(60, heightOf { PlaylistRow("Playlist", onClick = {}, modifier = row, summary = "3 songs", artwork = art, onMore = {}) })
    }

    @Test
    fun `a folder row is 60dp`() {
        assertEquals(60, heightOf { FolderRow("Music", FolderEntryKind.Folder, onClick = {}, modifier = row, summary = "3 songs", onMore = {}) })
    }

    @Test
    fun `a queue row is 60dp`() {
        assertEquals(60, heightOf { QueueRow("Title", "Artist", onClick = {}, modifier = row, artwork = art, duration = "3:42") })
    }

    @Test
    fun `an album track row is at most 56dp and still a full touch target`() {
        val height = heightOf { SongRow("Title", null, onClick = {}, modifier = row, trackNumber = 3, duration = "3:42", onMore = {}) }

        assertTrue("was $height", height in 48..56)
    }

    @Test
    fun `an album track row with an artist line is at most 56dp`() {
        val height = heightOf { SongRow("Title", "Guest artist", onClick = {}, modifier = row, trackNumber = 3, duration = "3:42", onMore = {}) }

        assertTrue("was $height", height in 48..56)
    }

    @Test
    fun `a row grows with large text`() {
        val height = heightOf(fontScale = 2f) { SongRow("Title", "Artist", onClick = {}, modifier = row, artwork = art, onMore = {}) }

        assertTrue("was $height", height > 60)
    }
}
