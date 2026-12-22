package com.simplecityapps.shuttle.model

import com.simplecityapps.shuttle.smartplaylist.song
import io.kotest.matchers.shouldBe
import kotlin.test.Test

class SongDerivedNamesTest {
    @Test
    fun `a single artist is the friendly name`() {
        song(id = 1, artists = listOf("Band")).friendlyArtistName shouldBe "Band"
    }

    @Test
    fun `no artists has no friendly name`() {
        song(id = 1, artists = emptyList()).friendlyArtistName shouldBe null
    }

    @Test
    fun `several artists join with the article-insensitive duplicates merged`() {
        song(id = 1, artists = listOf("The Band", "Band", "Guest")).friendlyArtistName shouldBe "The Band, Guest"
    }

    @Test
    fun `a song read on its own resolves its identity and credits from its tags`() {
        val song = song(id = 7, albumArtist = "Orchestra", artists = listOf("Orchestra", "Soloist"), album = "Disc")

        song.resolvedAlbumIdentity.albumArtists.map { it.name } shouldBe listOf("Orchestra")
        song.albumGroupKey shouldBe song.resolvedAlbumIdentity.groupKey
        song.artistCredits.map { it.groupKey } shouldBe ArtistCredits.credits(song.identityTags, song.resolvedAlbumIdentity).map { it.groupKey }
        song.artistCredits.size shouldBe 2
    }

    @Test
    fun `a song with no album still resolves an identity`() {
        val song = song(id = 3, albumArtist = null, artists = listOf("Solo"), album = null)

        song.resolvedAlbumIdentity.groupKey shouldBe song.albumGroupKey
        song.artistCredits.map { it.groupKey }.size shouldBe 1
    }

    @Test
    fun `an identity the library assigned wins over the song's own tags`() {
        val own = song(id = 5, albumArtist = "A", artists = listOf("A"), album = "X")
        val assigned = own.resolvedAlbumIdentity

        own.copy(albumIdentity = assigned).resolvedAlbumIdentity shouldBe assigned
    }
}
