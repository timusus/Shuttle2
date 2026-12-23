package com.simplecityapps.shuttle.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class AlbumDisplayArtistNameTest {

    private fun album(albumArtist: String?, artists: List<String>) = Album(
        name = "Album",
        albumArtist = albumArtist,
        artists = artists,
        songCount = artists.size,
        duration = 0,
        year = null,
        playCount = 0,
        lastSongPlayed = null,
        lastSongCompleted = null,
        groupKey = null,
        mediaProviders = emptyList(),
    )

    @Test
    fun albumArtistWinsOverTrackArtists() {
        assertEquals("Juniper Static", album("Juniper Static", listOf("Harbour Owl", "Tin Fox")).displayArtistName)
    }

    @Test
    fun missingOrBlankAlbumArtistFallsBackToTrackArtists() {
        listOf(null, "", "  ").forEach { albumArtist ->
            assertEquals("Harbour Owl, Tin Fox", album(albumArtist, listOf("Harbour Owl", "Tin Fox")).displayArtistName)
        }
    }

    @Test
    fun nullWithNeither() {
        assertNull(album(null, emptyList()).displayArtistName)
    }
}
