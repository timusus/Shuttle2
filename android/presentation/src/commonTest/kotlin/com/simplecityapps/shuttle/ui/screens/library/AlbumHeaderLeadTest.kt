package com.simplecityapps.shuttle.ui.screens.library

import com.simplecityapps.shuttle.model.Album
import kotlin.test.Test
import kotlin.test.assertEquals

class AlbumHeaderLeadTest {
    private fun album(albumArtist: String?, artists: List<String> = emptyList(), year: Int? = 2026) = Album(
        name = "A Pale White Dot", albumArtist = albumArtist, artists = artists, songCount = 12, duration = 0, year = year,
        playCount = 0, lastSongPlayed = null, lastSongCompleted = null, groupKey = null, mediaProviders = emptyList(),
    )

    @Test
    fun `artist leads the year outside artist detail`() {
        assertEquals(listOf("Mitski", "2026"), albumHeaderLead(album("Mitski"), showArtist = true))
    }

    @Test
    fun `falls back to the artist name`() {
        assertEquals(listOf("Boygenius", "2026"), albumHeaderLead(album(null, listOf("Boygenius")), showArtist = true))
    }

    @Test
    fun `omits an unknown artist`() {
        assertEquals(listOf("2026"), albumHeaderLead(album(null), showArtist = true))
        assertEquals(listOf("2026"), albumHeaderLead(album(""), showArtist = true))
    }

    @Test
    fun `artist detail keeps just the year`() {
        assertEquals(listOf("2026"), albumHeaderLead(album("Mitski"), showArtist = false))
        assertEquals(emptyList(), albumHeaderLead(album("Mitski", year = null), showArtist = false))
    }
}
