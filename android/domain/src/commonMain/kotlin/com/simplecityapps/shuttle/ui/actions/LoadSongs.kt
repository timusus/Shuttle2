package com.simplecityapps.shuttle.ui.actions

import com.simplecityapps.mediaprovider.repository.songs.SongRepository
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.query.SongQuery
import dev.zacsweers.metro.Inject

/**
 * The songs matching [SongQuery] once, waiting for the library to load: [ObserveSongs] without the updates. With
 * Offline mode on, server songs that aren't downloaded are left out unless [includeUnavailable].
 */
@Inject
class LoadSongs(
    private val songRepository: SongRepository,
    private val filterPlayableSongs: FilterPlayableSongs,
) {
    suspend operator fun invoke(
        query: SongQuery = SongQuery.All(),
        includeUnavailable: Boolean = false,
    ): List<Song> {
        val songs = songRepository.loadSongs(query)
        return if (includeUnavailable) songs else filterPlayableSongs(songs)
    }
}
