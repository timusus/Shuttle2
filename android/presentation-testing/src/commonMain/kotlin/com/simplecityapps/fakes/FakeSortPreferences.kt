package com.simplecityapps.fakes

import com.simplecityapps.mediaprovider.repository.playlists.PlaylistSortOrder
import com.simplecityapps.shuttle.sorting.AlbumArtistSortOrder
import com.simplecityapps.shuttle.sorting.AlbumSortOrder
import com.simplecityapps.shuttle.sorting.ArtistSongSortOrder
import com.simplecityapps.shuttle.sorting.GenreSortOrder
import com.simplecityapps.shuttle.sorting.SongListSort
import com.simplecityapps.shuttle.sorting.SongSortOrder
import com.simplecityapps.shuttle.ui.screens.library.SortPreferences
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

class FakeSortPreferences : SortPreferences {
    override var sortOrderSongList: SongSortOrder = SongSortOrder.Default
    override var sortOrderAlbumList: AlbumSortOrder = AlbumSortOrder.Default
    private val playlistListSortOrder = MutableStateFlow(PlaylistSortOrder.Default)
    override var sortOrderPlaylistList: PlaylistSortOrder
        get() = playlistListSortOrder.value
        set(value) {
            playlistListSortOrder.value = value
        }

    override fun observeSortOrderPlaylistList(): Flow<PlaylistSortOrder> = playlistListSortOrder
    override var sortOrderGenreList: GenreSortOrder = GenreSortOrder.Default
    override var sortOrderArtistList: AlbumArtistSortOrder = AlbumArtistSortOrder.Default
    override var sortOrderArtistDetail: ArtistSongSortOrder = ArtistSongSortOrder.Default
    val playlistSorts = mutableMapOf<String, SongListSort>()

    override fun playlistSort(key: String): SongListSort? = playlistSorts[key]

    override fun setPlaylistSort(key: String, sort: SongListSort) {
        playlistSorts[key] = sort
    }
}
