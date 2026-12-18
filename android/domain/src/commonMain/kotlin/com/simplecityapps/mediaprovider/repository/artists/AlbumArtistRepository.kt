package com.simplecityapps.mediaprovider.repository.artists

import com.simplecityapps.shuttle.model.AlbumArtist
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

interface AlbumArtistRepository {
    fun getAlbumArtists(query: AlbumArtistQuery): Flow<List<AlbumArtist>>

    /** The album artists matching [query] once the library has loaded; one-shot reads use this, not `getAlbumArtists(...).first()`. */
    suspend fun loadAlbumArtists(query: AlbumArtistQuery): List<AlbumArtist> = getAlbumArtists(query).first()
}
