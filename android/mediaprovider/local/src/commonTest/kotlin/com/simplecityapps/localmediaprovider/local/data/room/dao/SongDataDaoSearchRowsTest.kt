package com.simplecityapps.localmediaprovider.local.data.room.dao

import com.simplecityapps.localmediaprovider.local.data.room.database.InMemoryDatabaseTest
import com.simplecityapps.localmediaprovider.local.data.room.database.inMemoryMediaDatabaseBuilder
import com.simplecityapps.localmediaprovider.local.data.room.entity.SongData
import com.simplecityapps.localmediaprovider.local.repository.createSongData
import com.simplecityapps.shuttle.model.MediaProviderType
import io.kotest.matchers.shouldBe
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.time.Instant
import kotlinx.coroutines.test.runTest

/** [SongDataDao.searchRows] gives a name search the visible songs ([SongDataDao.countVisible]) with just the columns it scores. */
class SongDataDaoSearchRowsTest : InMemoryDatabaseTest() {
    private val database = inMemoryMediaDatabaseBuilder().build()
    private val dao = database.songDataDao()

    @AfterTest
    fun tearDown() {
        database.close()
    }

    private fun song(
        track: Int,
        durationMs: Int = 180_000,
        excluded: Boolean = false
    ): SongData = createSongData(album = "Album", track = track).copy(
        name = "Song $track",
        artists = listOf("Artist", "Guest"),
        genres = listOf("Rock", "Pop"),
        favouritedAt = Instant.fromEpochMilliseconds(1_000),
        duration = durationMs,
        excluded = excluded
    )

    @Test
    fun `the provider count is how many providers hold songs`() = runTest {
        dao.providerCount() shouldBe 0

        dao.insert(listOf(song(1), song(2)))
        dao.providerCount() shouldBe 1

        dao.insert(listOf(song(3).copy(mediaProvider = MediaProviderType.Plex, path = "/plex/3.mp3")))
        dao.providerCount() shouldBe 2
    }

    @Test
    fun `rows carry the scored columns and skip excluded and too short songs`() = runTest {
        dao.insert(listOf(song(1), song(2, excluded = true), song(3, durationMs = 5_000), song(4, durationMs = 0)))

        val rows = dao.searchRows(minDurationMs = 10_000).sortedBy { it.name }

        rows.map { it.name } shouldBe listOf("Song 1", "Song 4")
        rows.first().let { row ->
            row.album shouldBe "Album"
            row.albumArtist shouldBe "Artist"
            row.artists shouldBe listOf("Artist", "Guest")
            row.genres shouldBe listOf("Rock", "Pop")
            row.favouritedAt shouldBe Instant.fromEpochMilliseconds(1_000)
        }
    }
}
