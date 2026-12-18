package com.simplecityapps.shuttle.ui.screens.settings.downloads

import androidx.compose.ui.test.junit4.createComposeRule
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Render tests for [DownloadsScreen]: the resolved copy and sizes, and each control reaching its event.
 * The decisions are covered by `DownloadsViewStateTest`, and where each event goes by `DownloadsEventsTest`.
 */
@RunWith(RobolectricTestRunner::class)
class DownloadsScreenTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val robot = DownloadsRobot(composeTestRule)

    @Test
    fun `shows the empty state with nothing downloaded`() {
        robot.setContent(emptyDownloads())

        robot.assertDisplayed("No downloads yet")
        robot.assertRemoveAllAvailable(false)
    }

    @Test
    fun `lists the downloaded albums with their song counts`() {
        robot.setContent(readyDownloads())

        robot.assertDisplayed("Night Drive")
        robot.assertDisplayed("Low Tide")
        robot.assertDisplayed("10 songs · 80 MB")
        robot.assertDisplayed("1 song · 8.0 MB")
    }

    @Test
    fun `shows the storage downloads use`() {
        robot.setContent(readyDownloads(storageBytes = 88_000_000L))

        robot.assertDisplayed("88 MB used")
    }

    @Test
    fun `remove all asks first and then removes`() {
        robot.setContent(readyDownloads())

        robot.tapRemoveAll()
        robot.removeAllCount shouldBe 0
        robot.assertDisplayed("Remove 88 MB of downloads?")
        robot.tapText("Remove")

        robot.removeAllCount shouldBe 1
        robot.assertNotShown("Remove 88 MB of downloads?")
    }

    @Test
    fun `an album's menu asks first and then removes just that album`() {
        val albums = listOf(downloadedAlbum(), downloadedAlbum(name = "Low Tide", songCount = 1))
        robot.setContent(readyDownloads(albums, storageBytes = 80_000_000L))

        robot.tapFirstAlbumRemove()
        robot.removedAlbum shouldBe null
        robot.assertDisplayed("Remove Night Drive (80 MB)?")
        robot.tapText("Remove")

        robot.removedAlbum shouldBe albums[0]
        robot.removeAllCount shouldBe 0
    }

    @Test
    fun `cancelling an album's removal keeps it`() {
        robot.setContent(readyDownloads(listOf(downloadedAlbum()), storageBytes = 80_000_000L))

        robot.tapFirstAlbumRemove()
        robot.tapText("Cancel")

        robot.removedAlbum shouldBe null
        robot.assertNotShown("Remove Night Drive (80 MB)?")
    }

    @Test
    fun `cancelling remove all keeps the downloads`() {
        robot.setContent(readyDownloads())
        robot.tapRemoveAll()
        robot.tapText("Cancel")

        robot.removeAllCount shouldBe 0
        robot.assertDisplayed("Night Drive")
    }

    @Test
    fun `tapping an album opens it`() {
        val albums = listOf(downloadedAlbum(), downloadedAlbum(name = "Low Tide", songCount = 1))
        robot.setContent(readyDownloads(albums))

        robot.tapText("Low Tide")

        robot.openedAlbum shouldBe albums[1]
    }

    @Test
    fun `storage held without a complete album still shows the storage and Remove all, not the empty state`() {
        robot.setContent(DownloadsUiState(storageBytes = 5_000_000L, loading = false))

        robot.assertDisplayed("5.0 MB used")
        robot.assertRemoveAllAvailable(true)
        robot.assertNotShown("No downloads yet")
    }
}
