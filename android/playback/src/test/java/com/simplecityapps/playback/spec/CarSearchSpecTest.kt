package com.simplecityapps.playback.spec

import com.simplecityapps.playback.androidauto.MediaIdHelper
import com.simplecityapps.playback.fakes.testSong
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.query.SongQuery
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What Android Auto's search asks of the library: ranked, capped, and computed once however the car asks for it. */
@RunWith(RobolectricTestRunner::class)
class CarSearchSpecTest {
    private val harnesses = mutableListOf<SessionHarness>()

    @After
    fun tearDown() {
        harnesses.forEach(SessionHarness::release)
    }

    @Test
    fun `a search lists the best matches first, whatever order the library holds them in`() {
        val harness = harness(testSong(1, name = "Zed", album = "Moon"), testSong(2, name = "Moon"), testSong(3, name = "Other"))
        val browser = harness.connect()

        harness.await(browser.search("moon", null))
        val results = harness.await(browser.getSearchResult("moon", 0, 100, null)).value!!

        results.map { it.mediaMetadata.title.toString() } shouldBe listOf("Moon", "Zed")
    }

    @Test
    fun `a search lists at most the best 100 matches, read by id only`() {
        val harness = harness(*(1L..150L).map { id -> testSong(id, name = "Moon $id") }.toTypedArray())
        val browser = harness.connect()

        harness.await(browser.search("moon", null))
        val results = harness.await(browser.getSearchResult("moon", 0, 500, null)).value!!

        results shouldHaveSize MediaIdHelper.SEARCH_RESULT_LIMIT
        harness.songRepository.loadedQueries.forEach { query -> query.shouldBeInstanceOf<SongQuery.SongIds>() }
    }

    @Test
    fun `asking for a search's results after being told of them does not search again, and a new query does`() {
        val harness = harness(testSong(1, name = "Moon"), testSong(2, name = "Sun"))
        val browser = harness.connect()

        harness.await(browser.search("moon", null))
        harness.await(browser.getSearchResult("moon", 0, 100, null))
        harness.songRepository.searchEntryLoads.get() shouldBe 1

        harness.await(browser.search("sun", null))
        harness.await(browser.getSearchResult("sun", 0, 100, null)).value!!.map { it.mediaMetadata.title.toString() } shouldBe listOf("Sun")
        harness.songRepository.searchEntryLoads.get() shouldBe 2
    }

    @Test
    fun `searching again for the same words searches the library again`() {
        val harness = harness(testSong(1, name = "Moon"))
        val browser = harness.connect()

        harness.await(browser.search("moon", null))
        harness.await(browser.search("moon", null))

        harness.songRepository.searchEntryLoads.get() shouldBe 2
    }

    private fun harness(vararg songs: Song) = SessionHarness(songs = songs.toList(), car = true).also { harnesses += it }
}
