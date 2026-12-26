package com.simplecityapps.fakes

import com.simplecityapps.mediaprovider.SongPathRemap
import com.simplecityapps.mediaprovider.repository.songs.LoadedSongs
import com.simplecityapps.mediaprovider.repository.songs.SongRepository
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.query.SongQuery
import com.simplecityapps.shuttle.sorting.japaneseArtists
import com.simplecityapps.threadSafeList
import kotlin.time.Clock
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map

class FakeSongRepository : SongRepository {
    private val songs = MutableStateFlow<List<Song>?>(null)

    /** The lyrics [loadLyrics] returns, by song id. */
    val lyrics: MutableMap<Long, String> = mutableMapOf()

    override val loadedSongs = MutableStateFlow<LoadedSongs?>(null)

    fun setSongs(value: List<Song>) {
        songs.value = value
        loadedSongs.value = Loaded(value)
    }

    private class Loaded(private val songs: List<Song>) : LoadedSongs {
        override val japaneseArtists = japaneseArtists(songs)

        override fun get(songId: Long): Song? = songs.find { it.id == songId }

        override fun shared(song: Song): Song = songs.find { it == song } ?: song
    }

    /** Every [setPlaybackPosition] call as (song id, position), in order. Written from whichever thread calls it. */
    val playbackPositions: MutableList<Pair<Long, Int>> = threadSafeList()

    /** The id of every song passed to [recordPlayedThrough], in order. */
    val playedThroughSongs: MutableList<Long> = threadSafeList()

    /** When true, [observeSongs] applies the query's predicate, like the real repository. Off by default: most tests ignore queries. */
    var applyQueryPredicates: Boolean = false

    override val updatedSongIds: Flow<Set<Long>> = emptyFlow()

    /** How many times [observeSongs] was called: each read of the songs. */
    var observeSongsCalls = 0
        private set

    /** Every query [observeSongs] was called with, in order. */
    val queries: MutableList<SongQuery> = threadSafeList()

    /** Emits nothing until [setSongs] is first called, like the real repository before the library loads. */
    override fun observeSongs(query: SongQuery): Flow<List<Song>> {
        observeSongsCalls++
        queries += query
        val loaded = songs.filterNotNull()
        return if (applyQueryPredicates) loaded.map { songs -> songs.filter(query.predicate) } else loaded
    }

    override fun countSongs(): Flow<Int> = songs.filterNotNull().map { songs -> songs.count { !it.blacklisted } }

    override fun countSongsByProvider(): Flow<Map<MediaProviderType, Int>> = songs.filterNotNull().map { songs -> songs.filter { !it.blacklisted }.groupingBy { it.mediaProvider }.eachCount() }

    override suspend fun loadLyrics(songId: Long): String? = lyrics[songId]

    /** Every [setExcluded] call as (song ids, excluded), in order. */
    val excludedChanges: MutableList<Pair<List<Long>, Boolean>> = threadSafeList()

    /** Every [setExcluded] call as (songs, excluded), in order. */
    val excludedCalls: MutableList<Pair<List<Song>, Boolean>> = threadSafeList()

    /** How many times [clearExcludeList] ran. */
    var clearExcludeListCount = 0
        private set

    /** Every song passed to [remove], in order. */
    val removed: MutableList<Song> = threadSafeList()

    override suspend fun setExcluded(songs: List<Song>, excluded: Boolean) {
        excludedChanges += songs.map { it.id } to excluded
        excludedCalls += songs to excluded
    }

    /** Every [setFavourite] call as (song ids, favourite), in order; each also sets or clears the songs' favouritedAt. */
    val favouriteChanges: MutableList<Pair<List<Long>, Boolean>> = threadSafeList()

    override fun getFavouriteSongIds(): Flow<Set<Long>> = songs.filterNotNull().map { songs -> songs.filter { it.isFavourite }.map { it.id }.toSet() }

    override suspend fun setFavourite(songs: List<Song>, favourite: Boolean) {
        val byId = songs.associateBy { it.id }
        favouriteChanges += byId.keys.toList() to favourite
        this.songs.value = this.songs.value?.map { song ->
            val passedIn = byId[song.id] ?: return@map song
            when {
                favourite -> if (song.isFavourite) song else song.copy(favouritedAt = passedIn.favouritedAt ?: Clock.System.now())
                else -> song.copy(favouritedAt = null)
            }
        }
    }

    override suspend fun remove(song: Song) {
        removed += song
    }

    override suspend fun insert(songs: List<Song>, mediaProviderType: MediaProviderType) {}

    override suspend fun update(song: Song): Int = 0

    override suspend fun update(songs: List<Song>) {
        updatedSongs += songs
    }

    /** Every song passed to [update], in order. */
    val updatedSongs: MutableList<Song> = threadSafeList()

    override suspend fun removeAll(mediaProviderType: MediaProviderType) {}

    override suspend fun insertUpdateAndDelete(inserts: List<Song>, updates: List<Song>, deletes: List<Song>, mediaProviderType: MediaProviderType, importStartedAt: kotlin.time.Instant): Triple<Int, Int, Int> = Triple(0, 0, 0)

    override suspend fun remapPaths(
        remaps: List<SongPathRemap>,
        mediaProviderType: MediaProviderType
    ): List<SongPathRemap> = remaps

    override suspend fun setPlaybackPosition(song: Song, playbackPosition: Int) {
        playbackPositions += song.id to playbackPosition
    }

    override suspend fun recordPlayedThrough(song: Song) {
        playedThroughSongs += song.id
    }

    override suspend fun clearExcludeList() {
        clearExcludeListCount++
    }
}
