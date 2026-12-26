package com.simplecityapps.localmediaprovider.local.repository

import com.simplecityapps.localmediaprovider.local.data.room.dao.SongDataDao
import com.simplecityapps.localmediaprovider.local.data.room.dao.toSongs
import com.simplecityapps.localmediaprovider.local.data.room.entity.toSongData
import com.simplecityapps.localmediaprovider.local.data.room.entity.toSongDataUpdate
import com.simplecityapps.mediaprovider.SongPathRemap
import com.simplecityapps.mediaprovider.repository.songs.LoadedSongs
import com.simplecityapps.mediaprovider.repository.songs.SongRepository
import com.simplecityapps.mediaprovider.repository.songs.SongSearchEntry
import com.simplecityapps.mediaprovider.repository.songs.comparator
import com.simplecityapps.mediaprovider.repository.songs.toSearchEntry
import com.simplecityapps.shuttle.logging.Logger
import com.simplecityapps.shuttle.model.AlbumIndex
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.MinTrackLength
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.model.withAlbumIdentities
import com.simplecityapps.shuttle.query.SongQuery
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.withContext

@OptIn(ExperimentalCoroutinesApi::class)
class LocalSongRepository(
    val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
    private val songDataDao: SongDataDao,
    private val albumIndex: LibraryAlbumIndex,
    /** Songs shorter than this are left out of every query but a lookup by id; a change re-emits [observeSongs]. */
    private val minTrackLength: Flow<MinTrackLength> = flowOf(MinTrackLength.Off),
    /**
     * Merges each song's copies in every query but a lookup by id, which names the exact copy a playlist or the queue
     * holds, and one source's, which never holds two copies of a song.
     */
    private val copies: LibraryCopies = LibraryCopies(scope, ioDispatcher, songDataDao.getAll())
) : SongRepository {
    /** Buffered, so a write waits for a slow collector only once several writes are pending. */
    private val _updatedSongIds = MutableSharedFlow<Set<Long>>(extraBufferCapacity = UPDATE_BUFFER)

    override val updatedSongIds: SharedFlow<Set<Long>> = _updatedSongIds.asSharedFlow()

    override val loadedSongs: StateFlow<LoadedSongs?> = copies.loaded

    /**
     * Songs by id (a restored queue, a song a controller names) are read by id, so the cost is bounded by how many are
     * asked for rather than by the library, and come in no particular order, as their callers look them up by id;
     * every other query filters the whole library, in the query's sort order, and leaves out songs under the
     * [minTrackLength] (a lookup by id is for songs something already holds, a playlist's or the queue's, so it keeps them).
     */
    override fun observeSongs(query: SongQuery): Flow<List<Song>> {
        if (query is SongQuery.SongIds && query.songIds.isEmpty()) return flowOf(emptyList())
        if (query is SongQuery.SongIds) {
            return combine(songDataDao.getByIds(query.songIds), albumIndex.updates) { found, index ->
                found.withAlbumIdentities(index.identities).matching(query).let { songs -> if (query.withCopies) copies.withCopies(songs) else songs }
            }.flowOn(ioDispatcher)
        }
        return combine(copies.current, minTrackLength) { library, min ->
            (if (query.providerType == null) library.songs else library.raw).listed(query, min)
        }.flowOn(ioDispatcher)
    }

    /** Filtered after merging, so a merged song matches on the history of all its copies and keeps the id [LibraryCopies.standIns] names. */
    private fun List<Song>.listed(
        query: SongQuery,
        min: MinTrackLength
    ): List<Song> = filter(min::keeps).filter(query.predicate).matching(query).sortedWith(query.sortOrder.comparator)

    /** Counted in the database while copies aren't merged, so Home's first load needn't wait for the whole library. */
    override fun countSongs(): Flow<Int> = copies.enabled
        .flatMapLatest { merging ->
            if (merging) {
                combine(copies.current, minTrackLength) { library, min -> library.songs.count { song -> !song.blacklisted && min.keeps(song) } }
            } else {
                minTrackLength.flatMapLatest { min -> songDataDao.countVisible(min.seconds * 1000) }
            }
        }
        .distinctUntilChanged()
        .flowOn(ioDispatcher)

    override fun countSongsByProvider(): Flow<Map<MediaProviderType, Int>> = minTrackLength
        .flatMapLatest { min -> songDataDao.countVisibleByProvider(min.seconds * 1000) }
        .map { rows -> rows.associate { it.mediaProvider to it.count } }
        .distinctUntilChanged()
        .flowOn(ioDispatcher)

    /**
     * Reads the database directly rather than the shared song list, whose requery after a write can take a while for a
     * large library. An album's or album artist's songs (an album's page, playing it) are found in the library's
     * [LibraryAlbumIndex] and read by id, so the cost is the album's, not the library's; other queries read every song.
     */
    override suspend fun loadSongs(query: SongQuery): List<Song> = withContext(ioDispatcher) {
        val index = albumIndex.albumIndex()
        val songs = if (query is SongQuery.ExternalIds) {
            songDataDao.loadByExternalIds(query.externalIds)
        } else {
            index.songIdsFor(query)?.let { ids -> songDataDao.loadByIds(ids) } ?: songDataDao.get().toSongs()
        }
        val exact = query is SongQuery.SongIds || query is SongQuery.ExternalIds || query.providerType != null
        val min = if (query is SongQuery.SongIds) MinTrackLength.Off else minTrackLength.first()
        songs
            .withAlbumIdentities(index.identities)
            .let { found -> if (exact) found else copies.merge(found) }
            .let { found -> if (query is SongQuery.SongIds && query.withCopies) copies.withCopies(found) else found }
            .listed(query, min)
            // The rows just read stand in for the library's instances only where their data differs, so playing them holds no second copy.
            .let { found -> copies.loaded.value?.let { library -> found.map(library::shared) } ?: found }
    }

    /**
     * Read as columns unless copies merge: a group never holds two songs of one source, so merging only changes what
     * a library of several sources lists, and then it has to see whole songs to pick each group's stand-in.
     */
    override suspend fun loadSearchEntries(): List<SongSearchEntry> = withContext(ioDispatcher) {
        if (copies.enabled.first() && songDataDao.providerCount() > 1) {
            // The merged library is already in memory; re-reading and re-merging every song row would double the heap.
            val min = minTrackLength.first()
            return@withContext copies.current.first().songs.filter { song -> !song.blacklisted && min.keeps(song) }.map { song -> song.toSearchEntry() }
        }
        val identities = albumIndex.albumIndex().identities
        songDataDao.searchRows(minTrackLength.first().seconds * 1000).mapNotNull { row ->
            val identity = identities[row.id] ?: return@mapNotNull null
            SongSearchEntry(row.id, row.name, row.album, row.albumArtist, row.artists, row.genres, identity.groupKey, row.favouritedAt)
        }
    }

    override suspend fun loadLyrics(songId: Long): String? = withContext(ioDispatcher) { songDataDao.lyrics(songId) }

    override suspend fun loadProviderSongs(mediaProviderType: MediaProviderType): List<Song> = withContext(ioDispatcher) {
        songDataDao.getByProvider(mediaProviderType).toSongs().withAlbumIdentities(albumIndex.albumIndex().identities)
    }

    /** The ids of the songs [query] can match, when the index knows them: null to read every song. */
    private fun AlbumIndex.songIdsFor(query: SongQuery): List<Long>? = when (query) {
        is SongQuery.SongIds -> query.songIds
        is SongQuery.AlbumGroupKey -> query.key?.let(::songIds).orEmpty()
        is SongQuery.AlbumGroupKeys -> query.albumGroupKeys.flatMap { album -> album.key?.let(::songIds).orEmpty() }
        is SongQuery.ArtistGroupKey -> query.key?.let(::songIds).orEmpty()
        is SongQuery.ArtistGroupKeys -> query.artistGroupKeys.flatMap { artist -> artist.key?.let(::songIds).orEmpty() }
        else -> null
    }

    private fun List<Song>.matching(query: SongQuery): List<Song> = this
        .filter { song -> query.includeExcluded || !song.blacklisted }
        .filter { song -> query.providerType == null || song.mediaProvider == query.providerType }

    override suspend fun insert(
        songs: List<Song>,
        mediaProviderType: MediaProviderType
    ) {
        songDataDao.insert(songs.toSongData(mediaProviderType))
    }

    override suspend fun update(songs: List<Song>) {
        songDataDao.update(songs.toSongDataUpdate())
        publishUpdated(songs)
    }

    override suspend fun update(song: Song): Int = songDataDao.update(song.toSongDataUpdate()).also { publishUpdated(listOf(song)) }

    private suspend fun publishUpdated(songs: List<Song>) {
        if (songs.isNotEmpty()) _updatedSongIds.emit(songs.mapTo(mutableSetOf()) { song -> song.id })
    }

    override suspend fun remove(song: Song) {
        logger.debug { "Deleting song" }
        songDataDao.delete(song.id)
    }

    override suspend fun removeAll(mediaProviderType: MediaProviderType) {
        songDataDao.deleteAll(mediaProviderType)
    }

    override suspend fun insertUpdateAndDelete(
        inserts: List<Song>,
        updates: List<Song>,
        deletes: List<Song>,
        mediaProviderType: MediaProviderType,
        importStartedAt: Instant
    ): Triple<Int, Int, Int> = songDataDao
        .insertUpdateAndDelete(inserts.toSongData(mediaProviderType), updates.toSongData(mediaProviderType), deletes.toSongData(mediaProviderType), importStartedAt)
        .also { (inserted, updated) -> logger.info { "insertUpdateAndDelete(inserts: $inserted inserted, $updated updated)" } }
        .also { publishUpdated(updates) }

    override suspend fun remapPaths(
        remaps: List<SongPathRemap>,
        mediaProviderType: MediaProviderType
    ): List<SongPathRemap> = songDataDao.remapPaths(remaps, mediaProviderType) { remap, pathOwner ->
        logger.warn { "Not remapping song ${remap.songId}: song $pathOwner already has its path" }
    }

    override suspend fun setPlaybackPosition(
        song: Song,
        playbackPosition: Int
    ) {
        logger.debug { "Setting playback position to $playbackPosition for song: ${song.name}" }
        songDataDao.updatePlaybackPosition(song.id, playbackPosition)
    }

    override suspend fun recordPlayedThrough(song: Song) {
        logger.debug { "Recording song played through: ${song.name}" }
        songDataDao.recordPlayedThrough(song.id, song.duration)
    }

    override suspend fun setExcluded(
        songs: List<Song>,
        excluded: Boolean
    ) {
        // Every copy, so excluding a merged song doesn't bring its next-best copy forward in its place.
        val count = songDataDao.setExcluded(songs.flatMap { song -> copies.copiesOf(song) }.map { it.id }.distinct(), excluded)
        logger.debug { "$count song(s) excluded" }
    }

    override suspend fun setFavourite(
        songs: List<Song>,
        favourite: Boolean
    ) {
        // A merged song shows as a favourite while any copy is one, so a toggle on any copy applies to them all, at its time.
        val targets = songs.flatMap { song -> copies.copiesOf(song).map { copy -> copy.copy(favouritedAt = song.favouritedAt) } }
        val count = songDataDao.setFavourite(targets, favourite)
        logger.debug { "$count song(s) ${if (favourite) "favourited" else "unfavourited"}" }
    }

    /**
     * Read on its own rather than from the shared song list, so the heart follows a toggle without a whole-library
     * requery. A favourite copy also marks the merged song that stands for it, while the copy keeps its own id for a
     * playlist that holds it.
     */
    override fun getFavouriteSongIds(): Flow<Set<Long>> = combine(songDataDao.getFavouriteIds(), copies.standIns) { ids, standIns ->
        ids.toSet().let { favourites -> favourites + favourites.mapNotNull { id -> standIns[id]?.id } }
    }
        .distinctUntilChanged()
        .flowOn(ioDispatcher)

    override suspend fun clearExcludeList() {
        logger.debug { "Clearing excluded" }
        songDataDao.clearExcludeList()
    }

    private companion object {
        const val UPDATE_BUFFER = 16
    }
}

private val logger = Logger.tagged("LocalSongRepository")
