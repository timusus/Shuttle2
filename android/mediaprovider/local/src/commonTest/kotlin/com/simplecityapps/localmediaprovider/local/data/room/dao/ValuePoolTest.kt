package com.simplecityapps.localmediaprovider.local.data.room.dao

import com.simplecityapps.localmediaprovider.local.data.room.entity.SongData
import com.simplecityapps.localmediaprovider.local.repository.createSongData
import io.kotest.matchers.shouldBe
import kotlin.test.Test
import kotlin.test.assertSame

class ValuePoolTest {
    // Builds a new String instance, as a cursor does for each row.
    private fun fresh(value: String) = value.toCharArray().concatToString()

    private fun row(name: String, year: Int?) = createSongData(album = "Album").copy(
        name = name,
        year = year,
        album = fresh("Album"),
        albumArtist = fresh("Artist"),
        artists = listOf(fresh("Artist"), fresh("Guest")),
        genres = listOf(fresh("Rock")),
        mimeType = fresh("audio/flac"),
        mbArtistIds = listOf(fresh("id-1")),
        composer = fresh("Bach"),
        artworkVersion = fresh("tag-1"),
        artworkItemId = fresh("item-1"),
        composerSort = fresh("Bach, J.S.")
    )

    @Test
    fun `songs mapped in one read share their repeated values`() {
        val rows: List<SongData> = listOf(row("One", 1999), row("Two", 1999))

        val (one, two) = rows.toSongs()

        assertSame(one.album, two.album)
        assertSame(one.albumArtist, two.albumArtist)
        assertSame(one.artists, two.artists)
        assertSame(one.artists[1], two.artists[1])
        assertSame(one.genres, two.genres)
        assertSame(one.mimeType, two.mimeType)
        assertSame(one.mbArtistIds, two.mbArtistIds)
        assertSame(one.composer, two.composer)
        assertSame(one.artworkVersion, two.artworkVersion)
        assertSame(one.artworkItemId, two.artworkItemId)
        assertSame(one.composerSort, two.composerSort)
        assertSame(one.date, two.date)
        one.name shouldBe "One"
        two.name shouldBe "Two"
    }

    @Test
    fun `pooling leaves each song equal to one mapped alone`() {
        val rows = listOf(row("One", 1999), row("Two", null))

        rows.toSongs() shouldBe rows.map { it.toSong() }
    }
}
