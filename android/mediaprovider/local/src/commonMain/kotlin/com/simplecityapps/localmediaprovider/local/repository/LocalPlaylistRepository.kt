package com.simplecityapps.localmediaprovider.local.repository

import com.simplecityapps.localmediaprovider.local.data.room.dao.PlaylistDataDao
import com.simplecityapps.localmediaprovider.local.data.room.dao.PlaylistSongJoinDao
import com.simplecityapps.localmediaprovider.local.data.room.entity.PlaylistData
import com.simplecityapps.localmediaprovider.local.data.room.entity.PlaylistSongJoin
import com.simplecityapps.mediaprovider.ImportedPlaylistStore
import com.simplecityapps.mediaprovider.MediaImporter
import com.simplecityapps.mediaprovider.PlaylistEdit
import com.simplecityapps.mediaprovider.PlaylistListing
import com.simplecityapps.mediaprovider.PlaylistUpdateData
import com.simplecityapps.mediaprovider.ServerPlaylistSync
import com.simplecityapps.mediaprovider.repository.playlists.PlaylistQuery
import com.simplecityapps.mediaprovider.repository.playlists.PlaylistRepository
import com.simplecityapps.mediaprovider.repository.playlists.comparator
import com.simplecityapps.shuttle.logging.Logger
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.Playlist
import com.simplecityapps.shuttle.model.PlaylistSong
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.sorting.PlaylistSongSortOrder
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext

/**
 * True for playlists imported from a local .m3u file (their [Playlist.externalId] is the file's path as a `file://` URI, or
 * its SAF document URI if it has no path, set by `TaglibMediaProvider.findPlaylists`) - the only ones with a file to keep in
 * sync when their songs change.
 */
internal fun Playlist.isM3uSynced(): Boolean = isM3uSynced(mediaProvider, externalId)

private fun isM3uSynced(
    mediaProvider: MediaProviderType,
    externalId: String?
): Boolean = mediaProvider == MediaProviderType.Shuttle && externalId != null

class LocalPlaylistRepository(
    private val scope: CoroutineScope,
    private val ioDispatcher: CoroutineDispatcher,
    private val playlistDataDao: PlaylistDataDao,
    private val playlistSongJoinDao: PlaylistSongJoinDao,
    private val fileSync: PlaylistFileSync,
    private val albumIndex: LibraryAlbumIndex,
    /** Sends the edits to a playlist imported from a media server back to that server. */
    private val serverSync: ServerPlaylistSync? = null
) : PlaylistRepository,
    ImportedPlaylistStore {
    private val playlistsRelay: StateFlow<List<Playlist>?> by lazy {
        playlistDataDao
            .getAll()
            .flowOn(ioDispatcher)
            .stateIn(scope, SharingStarted.Lazily, null)
    }

    override fun getPlaylists(query: PlaylistQuery): Flow<List<Playlist>> = playlistsRelay
        .filterNotNull()
        .map { playlists ->
            playlists
                .filter(query.predicate)
                .toMutableList()
                .sortedWith(query.sortOrder.comparator)
        }

    override suspend fun createPlaylist(
        name: String,
        mediaProviderType: MediaProviderType,
        songs: List<Song>?,
        externalId: String?
    ): Playlist {
        val playlistId =
            playlistDataDao.insert(
                PlaylistData(
                    name = name,
                    sortOrder = PlaylistSongSortOrder.Position,
                    mediaProviderType = mediaProviderType,
                    externalId = externalId
                ),
                songIds = songs.orEmpty().inLibrary().map { song -> song.id }
            )
        val playlist = playlistDataDao.getPlaylist(playlistId)
        logger.debug { "Created playlist: ${playlist.name} with ${playlist.songCount} songs}" }
        return playlist
    }

    /**
     * An m3u file's playlist is usually not written back: it has just been read from the file, which already holds the edits
     * made to it in S2 ([syncM3uFile]), so it's given exactly the file's songs. One holding edits its file couldn't take (it
     * isn't writable, as one MediaStore lists outside every granted folder) keeps them, as a media server's playlist does,
     * which never hears of them: it keeps the songs added in S2 and gains the file's or server's new ones. Its file is then
     * written, as it may be writable now (its folder granted since).
     */
    override suspend fun storePlaylist(playlist: PlaylistUpdateData) = withContext(ioDispatcher) {
        val m3u = isM3uSynced(playlist.mediaProviderType, playlist.externalId)
        if (m3u) {
            adoptFormerId(playlist.externalId)
        }
        val unwrittenEdits = m3u && fileSync.holdsUnwrittenEdits(playlist.externalId)
        playlistDataDao.storeImported(
            playlist.toPlaylistData(),
            songIds = playlist.songs.inLibrary().map { song -> song.id },
            replaceSongs = m3u && !unwrittenEdits
        )
        if (unwrittenEdits) {
            playlistDataDao.getImportedPlaylistData(playlist.mediaProviderType, playlist.externalId)?.let { stored -> syncM3uFile(playlistDataDao.getPlaylist(stored.id)) }
        }
    }

    /**
     * Moves the playlist stored under an older id for the m3u file [externalId] names (its document URI, before playlists were
     * known by their file path, or the same path in another case) to [externalId], keeping its songs, order and name, so the
     * file isn't imported again as a second playlist.
     */
    private suspend fun adoptFormerId(externalId: String) {
        if (playlistDataDao.getImportedPlaylistData(MediaProviderType.Shuttle, externalId) != null) return
        playlistDataDao.getImportedPlaylistData(MediaProviderType.Shuttle)
            .filter { stored -> fileSync.currentId(checkNotNull(stored.externalId)).equals(externalId, ignoreCase = true) }
            .minByOrNull { stored -> stored.id }
            ?.let { stored ->
                logger.debug { "Playlist ${stored.name} moved from ${stored.externalId} to $externalId" }
                playlistDataDao.update(stored.copy(externalId = externalId))
                fileSync.moveUnwrittenMark(checkNotNull(stored.externalId), externalId)
            }
    }

    override suspend fun reconcilePlaylists(
        type: MediaProviderType,
        listing: PlaylistListing,
        listingComplete: Boolean,
        lastServerSongs: Map<String, Set<Long>>
    ) = withContext(ioDispatcher) {
        playlistDataDao.reconcileImported(
            mediaProviderType = type,
            playlists = listing.playlists.map { playlist -> playlist.toPlaylistData() to playlist.songs.inLibrary().map { song -> song.id } },
            unread = listing.unread,
            unchanged = listing.unchanged,
            deleteUnlisted = listingComplete,
            lastServerSongIds = lastServerSongs
        )
    }

    override suspend fun storedPlaylistIds(type: MediaProviderType): Set<String> = withContext(ioDispatcher) {
        playlistDataDao.importedPlaylistIdsWithSongs(type).toSet()
    }

    private fun PlaylistUpdateData.toPlaylistData() = PlaylistData(
        name = name,
        sortOrder = PlaylistSongSortOrder.Position,
        mediaProviderType = mediaProviderType,
        externalId = externalId
    )

    override suspend fun addToPlaylist(
        playlist: Playlist,
        songs: List<Song>
    ) = serverEdit(playlist) {
        val next = (playlistSongJoinDao.maxSortOrder(playlist.id) ?: -1L) + 1
        playlistSongJoinDao.insert(
            songs.inLibrary().mapIndexed { i, song ->
                PlaylistSongJoin(
                    playlistId = playlist.id,
                    songId = song.id,
                    sortOrder = next + i
                )
            }
        )
        syncM3uFile(playlist)
        sendToServer(playlist, songs.inLibrary()) { playlistId, paths -> PlaylistEdit.Add(playlistId, paths) }
    }

    override suspend fun removeFromPlaylist(
        playlist: Playlist,
        playlistSongs: List<PlaylistSong>
    ) = serverEdit(playlist) {
        // Read before the delete: the server is told which copy of a song went, counted among those the playlist held
        val before =
            if (sendsToServer(playlist)) {
                playlistSongJoinDao.getSongsForPlaylist(playlist.id).firstOrNull().orEmpty().sortedBy { playlistSong -> playlistSong.sortOrder }
            } else {
                emptyList()
            }
        val removedIds = playlistSongs.map { playlistSong -> playlistSong.id }.toSet()
        playlistSongJoinDao.delete(
            playlistId = playlist.id,
            playlistSongIds = removedIds.toTypedArray()
        )
        syncM3uFile(playlist)
        // Only the server's own songs can be in its playlist
        val positions = before.indices.filter { index -> before[index].id in removedIds && before[index].song.mediaProvider == playlist.mediaProvider }
        if (positions.isNotEmpty()) {
            sendToServer(playlist) { playlistId -> PlaylistEdit.Remove.at(playlistId, before.map { playlistSong -> playlistSong.song.path }, positions) }
        }
    }

    override suspend fun removeSongsFromPlaylist(
        playlist: Playlist,
        songs: List<Song>
    ) = serverEdit(playlist) {
        playlistSongJoinDao.deleteSongs(
            playlistId = playlist.id,
            songIds = songs.map { it.id }.toTypedArray()
        )
        syncM3uFile(playlist)
        sendToServer(playlist, songs) { playlistId, paths -> PlaylistEdit.Remove(playlistId, paths, everyEntry = true) }
    }

    override suspend fun getMemberSongIds(playlist: Playlist): Set<Long> = playlistSongJoinDao.getSongIds(playlist.id).toSet()

    override fun getSongsForPlaylist(playlist: Playlist): Flow<List<PlaylistSong>> = playlistSongJoinDao.getSongsForPlaylist(playlist.id)
        .withAlbumIdentities()
        .map { playlistSongs -> playlistSongs.sortedForPlaylist(playlist) }

    /**
     * The DAO's grouping query returns one representative song per album, in no useful order - so the playlist's
     * own sort is applied here, the same way [getSongsForPlaylist] applies it, then one song per album identity is kept
     * before taking [limit].
     */
    override fun getPlaylistCoverSongs(playlist: Playlist, limit: Int): Flow<List<Song>> = playlistSongJoinDao.getCoverSongsForPlaylist(playlist.id)
        .withAlbumIdentities()
        .map { playlistSongs -> playlistSongs.sortedForPlaylist(playlist).map { it.song }.distinctBy { it.resolvedAlbumIdentity.groupKey }.take(limit) }

    /** Each song holding its album identity, from the library's index as it is when the songs are read. */
    private fun Flow<List<PlaylistSong>>.withAlbumIdentities(): Flow<List<PlaylistSong>> = combine(this, albumIndex.updates) { entries, index ->
        entries.map { entry -> index.identities[entry.song.id]?.let { entry.copy(song = entry.song.copy(albumIdentity = it)) } ?: entry }
    }

    override suspend fun deletePlaylist(playlist: Playlist) = serverEdit(playlist) {
        playlistDataDao.delete(playlist.id)
        sendToServer(playlist) { playlistId -> PlaylistEdit.Delete(playlistId) }
    }

    override suspend fun deleteAll(mediaProviderType: MediaProviderType) = playlistDataDao.deleteAll(mediaProviderType)

    override suspend fun clearPlaylist(playlist: Playlist) = serverEdit(playlist) {
        val songs = if (sendsToServer(playlist)) playlistSongJoinDao.getSongsForPlaylist(playlist.id).firstOrNull().orEmpty().map { playlistSong -> playlistSong.song } else emptyList()
        playlistDataDao.clear(playlist.id)
        syncM3uFile(playlist)
        sendToServer(playlist, songs) { playlistId, paths -> PlaylistEdit.Remove(playlistId, paths, everyEntry = true) }
    }

    override suspend fun renamePlaylist(
        playlist: Playlist,
        name: String
    ) = serverEdit(playlist) {
        playlistDataDao.update(
            PlaylistData(
                id = playlist.id,
                name = name,
                externalId = playlist.externalId,
                mediaProviderType = playlist.mediaProvider,
                sortOrder = playlist.sortOrder,
                sortDescending = playlist.sortDescending
            )
        )
        sendToServer(playlist) { playlistId -> PlaylistEdit.Rename(playlistId, name) }
    }

    override suspend fun updatePlaylistSortOder(
        playlist: Playlist,
        sortOrder: PlaylistSongSortOrder,
        sortDescending: Boolean
    ) {
        playlistDataDao.update(
            PlaylistData(
                id = playlist.id,
                name = playlist.name,
                externalId = playlist.externalId,
                mediaProviderType = playlist.mediaProvider,
                sortOrder = sortOrder,
                sortDescending = sortDescending
            )
        )
    }

    override suspend fun updatePlaylistSongsSortOder(
        playlist: Playlist,
        playlistSongs: List<PlaylistSong>
    ) = serverEdit(playlist) {
        playlistSongJoinDao.updateSortOrder(
            playlistSongs.map { playlistSong ->
                PlaylistSongJoin(
                    playlistId = playlist.id,
                    songId = playlistSong.song.id,
                    sortOrder = playlistSong.sortOrder
                ).apply {
                    id = playlistSong.id
                }
            }
        )
        syncM3uFile(playlist)
        if (sendsToServer(playlist)) {
            // The whole playlist, in its new order: the songs moved are only part of it
            val songs = playlistSongJoinDao.getSongsForPlaylist(playlist.id).firstOrNull().orEmpty().sortedBy { playlistSong -> playlistSong.sortOrder }
            sendToServer(playlist, songs.map { playlistSong -> playlistSong.song }) { playlistId, paths -> PlaylistEdit.Reorder(playlistId, paths) }
        }
    }

    /** Runs [edit] as one step with the import's playlist write, so the import can't overwrite it before it's queued. */
    private suspend fun serverEdit(
        playlist: Playlist,
        edit: suspend () -> Unit
    ) {
        val sync = serverSync
        if (sync != null && sendsToServer(playlist)) sync.editing(edit) else edit()
    }

    private fun sendsToServer(playlist: Playlist): Boolean = playlist.mediaProvider.remote && playlist.externalId != null && serverSync?.handles(playlist.mediaProvider) == true

    /**
     * Queues [edit] of [songs] to [playlist] for its media server, if it came from one. Only that server's own songs go: a song from
     * anywhere else can't be in its playlist, so it stays in the playlist in S2 alone.
     */
    private suspend fun sendToServer(
        playlist: Playlist,
        songs: List<Song>,
        edit: (playlistId: String, songPaths: List<String>) -> PlaylistEdit
    ) {
        val paths = songs.filter { song -> song.mediaProvider == playlist.mediaProvider }.map { song -> song.path }
        if (paths.isNotEmpty()) {
            sendToServer(playlist) { playlistId -> edit(playlistId, paths) }
        }
    }

    /** Queues [edit] to [playlist] itself (its title, or deleting it) for its media server, if it came from one. */
    private suspend fun sendToServer(
        playlist: Playlist,
        edit: (playlistId: String) -> PlaylistEdit
    ) {
        val sync = serverSync ?: return
        val playlistId = playlist.externalId ?: return
        if (sendsToServer(playlist)) {
            sync.enqueue(playlist.mediaProvider, edit(playlistId))
        }
    }

    /** Writes an m3u-imported [playlist]'s songs back to its file after they change; see [PlaylistFileSync]. */
    private suspend fun syncM3uFile(playlist: Playlist) {
        if (!playlist.isM3uSynced()) {
            return
        }
        fileSync.write(playlist, getSongsForPlaylist(playlist).firstOrNull().orEmpty().map { it.song })
    }
}

/**
 * The songs that can be saved to a playlist. A file opened from another app that isn't in the library (e.g. from
 * the queue) has no song row for a playlist to refer to, so it's left out rather than failing the whole write.
 */
private fun List<Song>.inLibrary(): List<Song> = filter { song -> song.isInLibrary }

private fun List<PlaylistSong>.sortedForPlaylist(playlist: Playlist): List<PlaylistSong> {
    val comparator = playlist.sortOrder.comparator
    return sortedWith(if (playlist.sortDescending) comparator.reversed() else comparator)
}

private val logger = Logger.tagged("LocalPlaylistRepository")
