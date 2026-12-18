package com.simplecityapps.mediaprovider.repository.albums

import com.simplecityapps.shuttle.model.Album
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first

interface AlbumRepository {
    fun getAlbums(query: AlbumQuery): Flow<List<com.simplecityapps.shuttle.model.Album>>

    /** The albums matching [query] once the library has loaded; one-shot reads use this, not `getAlbums(...).first()`. */
    suspend fun loadAlbums(query: AlbumQuery): List<Album> = getAlbums(query).first()
}
