package com.simplecityapps.shuttle.ui.screens.library.playlists

import com.simplecityapps.mediaprovider.repository.playlists.PlaylistQuery
import com.simplecityapps.mediaprovider.repository.playlists.PlaylistRepository
import com.simplecityapps.mediaprovider.repository.playlists.comparator
import com.simplecityapps.shuttle.model.Playlist
import com.simplecityapps.shuttle.ui.screens.library.SortPreferences
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

/** Every playlist in the order chosen on the Playlists tab, re-ordered when that choice changes. */
class ObserveOrderedPlaylists @Inject constructor(
    private val playlistRepository: PlaylistRepository,
    private val sortPreferences: SortPreferences,
) {
    operator fun invoke(): Flow<List<Playlist>> = combine(
        playlistRepository.getPlaylists(PlaylistQuery.All(mediaProviderType = null)),
        sortPreferences.observeSortOrderPlaylistList(),
    ) { playlists, sortOrder -> playlists.sortedWith(sortOrder.comparator) }
}
