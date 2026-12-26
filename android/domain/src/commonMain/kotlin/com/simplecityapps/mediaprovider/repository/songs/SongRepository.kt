package com.simplecityapps.mediaprovider.repository.songs

import com.simplecityapps.mediaprovider.SongPathRemap
import com.simplecityapps.shuttle.model.AlbumArtistGroupKey
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.query.SongQuery
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

interface SongRepository {
    /** The songs matching [query], again on every change; never emits before the library has loaded. */
    fun observeSongs(query: SongQuery): Flow<List<Song>>

    /** How many songs [observeSongs] of [SongQuery.All] holds (not excluded, not under the minimum track length), a song held by several sources once. */
    fun countSongs(): Flow<Int>

    /** The songs each media provider holds, as [countSongs] counts them but a song held by several sources counted for each; a provider with no songs has no entry. */
    fun countSongsByProvider(): Flow<Map<MediaProviderType, Int>>

    /**
     * The songs matching [query] as stored now, including any write that has returned. [observeSongs] can lag a write (the local
     * repository shares one song list across its collectors and requeries it only after the write), so read this when the next
     * step depends on what was just written.
     */
    suspend fun loadSongs(query: SongQuery): List<Song> = observeSongs(query).first()

    /** One [SongSearchEntry] for each song [loadSongs] of [SongQuery.All] lists, in no particular order, without reading the songs whole. */
    suspend fun loadSearchEntries(): List<SongSearchEntry> = loadSongs(SongQuery.All()).map { it.toSearchEntry() }

    /**
     * The lyrics stored for the song with [songId], or null when it has none. The songs [observeSongs] and [loadSongs] return
     * leave their [Song.lyrics] out, so a library's lyrics aren't held in memory: read them here when they're shown.
     */
    suspend fun loadLyrics(songId: Long): String?

    /**
     * Every song stored for [mediaProviderType], unfiltered: what an import diffs against, so it sees the songs a minimum
     * track length hides in the library.
     */
    suspend fun loadProviderSongs(mediaProviderType: MediaProviderType): List<Song> = loadSongs(SongQuery.All(includeExcluded = true, providerType = mediaProviderType))

    /**
     * The ids of the songs whose stored metadata a write has just replaced ([update], and the updates of
     * [insertUpdateAndDelete]: a tag edit, a rescan, a remote sync), once per write, after it's stored. Play counts,
     * positions, exclusion and removals aren't reported here.
     */
    val updatedSongIds: Flow<Set<Long>>

    /**
     * The library as it's held in memory now, the instances [observeSongs] lists, or null before it has loaded; watching
     * this doesn't start the load. A song keeps its instance from one snapshot to the next until its data changes.
     */
    val loadedSongs: StateFlow<LoadedSongs?> get() = notLoaded

    suspend fun insert(
        songs: List<Song>,
        mediaProviderType: MediaProviderType
    )

    suspend fun update(song: Song): Int

    suspend fun update(songs: List<Song>)

    suspend fun remove(song: Song)

    suspend fun removeAll(mediaProviderType: MediaProviderType)

    /**
     * Stores an import's changes. [importStartedAt] is when it began listing: a favourite sent to a server since then may
     * be missing from [updates], so theirs is ignored for that song.
     */
    suspend fun insertUpdateAndDelete(
        inserts: List<Song>,
        updates: List<Song>,
        deletes: List<Song>,
        mediaProviderType: MediaProviderType,
        importStartedAt: Instant = Clock.System.now()
    ): Triple<Int, Int, Int>

    /**
     * Applies each remap that doesn't clash with a [mediaProviderType] song already stored under its path, in one
     * transaction.
     *
     * @return the remaps applied
     */
    suspend fun remapPaths(
        remaps: List<SongPathRemap>,
        mediaProviderType: MediaProviderType
    ): List<SongPathRemap>

    suspend fun setPlaybackPosition(
        song: Song,
        playbackPosition: Int
    )

    /** Sets [song]'s playback position to its own duration and increments its play count, as one write. */
    suspend fun recordPlayedThrough(song: Song)

    suspend fun setExcluded(
        songs: List<Song>,
        excluded: Boolean
    )

    suspend fun clearExcludeList()

    /** Stored with the song whatever its provider; a song keeping its [Song.favouritedAt] lets an Undo restore its place. */
    suspend fun setFavourite(
        songs: List<Song>,
        favourite: Boolean
    )

    /** The ids of the favourite songs (excluded ones included), again whenever they change. */
    fun getFavouriteSongIds(): Flow<Set<Long>> = observeSongs(SongQuery.Favourites)
        .map { songs -> songs.mapTo(mutableSetOf()) { song -> song.id } }
}

/** One snapshot of the songs a library holds in memory, so the queue shares them rather than holding a second copy of each. */
interface LoadedSongs {
    /** The album artists whose kanji names are Japanese: [com.simplecityapps.shuttle.sorting.japaneseArtists] of every song. */
    val japaneseArtists: Set<AlbumArtistGroupKey>

    /** The song with [songId] as the library lists it, else as its exact copy, or null if the library doesn't hold it. */
    operator fun get(songId: Long): Song?

    /** The library's own instance with [song]'s id and data, or [song] itself when it holds none. */
    fun shared(song: Song): Song
}

private val notLoaded: StateFlow<LoadedSongs?> = MutableStateFlow(null)
