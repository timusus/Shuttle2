package com.simplecityapps.shuttle.ui.actions

import com.simplecityapps.playback.queue.QueueOperations
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.platform.PlatformFeatures
import com.simplecityapps.shuttle.settings.AppearanceSettings
import com.simplecityapps.shuttle.settings.ObserveSetting
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf

/**
 * The actions the shared actions sheet offers for a selection, in display order, updating as downloads change.
 *
 * - Play, Shuffle, Play next, Add to queue, Add to playlist: everything but the queue, which only offers Add to
 *   playlist (save the queue).
 * - Play from: a single merged song with playable copies from two or more sources, right after Play, while merging is on.
 *   Opens a copy picker.
 * - Play after this work: right after Play next, while the current song is in a work run and classical display is on.
 * - Start radio: a single song, album or artist.
 * - Go to album: a single song. Go to artist: a single song or album.
 * - Edit tags: when every provider in the selection supports tag editing (local files only).
 * - Song info: a single song.
 * - Share: songs and albums.
 * - Exclude: songs, albums, artists and genres; it runs straight away with an Undo (redesign owner decision 11).
 * - Delete: songs and albums, when every song can be deleted (a local file, not a remote provider's). An album with a
 *   server song, or a server copy of one, offers none.
 * - Download: when any of the selection's remote songs isn't downloaded or downloading. Remove download: when any is.
 *   Local songs never offer either, nor does a platform without offline downloads ([PlatformFeatures]).
 */
class AvailableMediaActions @Inject constructor(
    private val resolveSongs: ResolveSongs,
    private val songDownloader: SongDownloader,
    private val platformFeatures: PlatformFeatures,
    private val queueOperations: QueueOperations,
    private val observeSetting: ObserveSetting,
    private val observeCopyContext: ObserveCopyContext,
) {
    operator fun invoke(selection: MediaSelection): Flow<List<MediaActionType>> {
        val base = withAlbumDelete(withPlayFrom(withPlayAfterWork(baseActions(selection), selection), selection), selection)
        if (!platformFeatures.offlineDownloads || selection.mediaProviders?.any { it.remote } != true) return base
        return flow {
            val songs = resolveSongs(selection)
            emitAll(base.combine(songDownloader.observeHeldPaths()) { actions, heldPaths -> actions + downloadActions(songs, heldPaths) })
        }
    }

    /**
     * Delete for albums follows the other actions once their songs have resolved. A merged song with a server copy rules
     * it out: the album would stay, listed from the server.
     */
    private fun withAlbumDelete(actions: Flow<List<MediaActionType>>, selection: MediaSelection): Flow<List<MediaActionType>> {
        val albums = (selection as? MediaSelection.Albums)?.albums.orEmpty()
        if (albums.isEmpty() || !albums.all { album -> album.mediaProviders.isNotEmpty() && album.mediaProviders.none { it.remote } }) return actions
        val deletable = flow {
            emit(false)
            val songs = resolveSongs(selection)
            emit(songs.isNotEmpty() && songs.all { song -> song.isDeletable && song.copies.none { it.mediaProvider.remote } })
        }
        return combine(actions, deletable) { list, delete -> if (delete) list + MediaActionType.Delete else list }.distinctUntilChanged()
    }

    /** Play after this work follows Play next while classical display is on and the current song is in a work run. */
    private fun withPlayAfterWork(actions: List<MediaActionType>, selection: MediaSelection): Flow<List<MediaActionType>> {
        val at = actions.indexOf(MediaActionType.PlayNext)
        if (at < 0 || selection is MediaSelection.Queue) return flowOf(actions)
        return combine(queueOperations.queueStateFlow, observeSetting(AppearanceSettings.ClassicalDisplay)) { state, classical ->
            if (classical && PlayAfterWork.offered(state.items.map { it.song }, state.currentPosition)) {
                actions.toMutableList().apply { add(at + 1, MediaActionType.PlayAfterWork) }
            } else {
                actions
            }
        }.distinctUntilChanged()
    }

    /** Play from follows Play for a single song with playable copies in two or more sources, while merging is on. */
    private fun withPlayFrom(actions: Flow<List<MediaActionType>>, selection: MediaSelection): Flow<List<MediaActionType>> {
        val song = (selection as? MediaSelection.Songs)?.songs?.singleOrNull()
        if (song == null || song.copies.map { it.mediaProvider }.distinct().size < 2) return actions
        return combine(actions, observeCopyContext()) { list, context ->
            val at = list.indexOf(MediaActionType.Play)
            val playable = song.copies.filter { context.availability.isPlayable(it) }.map { it.mediaProvider }.distinct().size
            if (context.mergeCopies && playable >= 2 && at >= 0) list.toMutableList().apply { add(at + 1, MediaActionType.PlayFrom) } else list
        }
    }

    private fun baseActions(selection: MediaSelection): List<MediaActionType> = buildList {
        if (selection is MediaSelection.Queue) {
            add(MediaActionType.AddToPlaylist)
            return@buildList
        }
        addAll(listOf(MediaActionType.Play, MediaActionType.Shuffle, MediaActionType.PlayNext, MediaActionType.AddToQueue, MediaActionType.AddToPlaylist))

        val singleSong = (selection as? MediaSelection.Songs)?.songs?.singleOrNull()
        val singleAlbum = (selection as? MediaSelection.Albums)?.albums?.singleOrNull()
        val singleArtist = (selection as? MediaSelection.AlbumArtists)?.albumArtists?.singleOrNull()
        if (singleSong != null || singleAlbum != null || singleArtist != null) add(MediaActionType.StartRadio)
        if (singleSong != null) add(MediaActionType.GoToAlbum)
        if (singleSong != null || (selection as? MediaSelection.Albums)?.albums?.size == 1) add(MediaActionType.GoToArtist)

        val providers = selection.mediaProviders
        if (!providers.isNullOrEmpty() && providers.all { it.supportsTagEditing }) add(MediaActionType.EditTags)

        if (singleSong != null) add(MediaActionType.SongInfo)
        if (selection is MediaSelection.Songs || selection is MediaSelection.Albums) add(MediaActionType.Share)

        when (selection) {
            is MediaSelection.Songs, is MediaSelection.Albums, is MediaSelection.AlbumArtists, is MediaSelection.Genres ->
                add(MediaActionType.Exclude)

            else -> Unit
        }

        if (selection is MediaSelection.Songs && selection.songs.isNotEmpty() && selection.songs.all { it.isDeletable }) {
            add(MediaActionType.Delete)
        }
    }

    private val Song.isDeletable: Boolean
        get() = canBeDeleted() && !mediaProvider.remote
}

/**
 * Download when any of [songs]' remote songs isn't in [heldPaths] (downloaded or on its way), Remove download when any
 * is; neither for local songs.
 */
fun downloadActions(songs: List<Song>, heldPaths: Set<String>): List<MediaActionType> {
    val remotePaths = songs.filter { it.mediaProvider.remote }.map { it.path }
    if (remotePaths.isEmpty()) return emptyList()
    return buildList {
        if (remotePaths.any { it !in heldPaths }) add(MediaActionType.Download)
        if (remotePaths.any { it in heldPaths }) add(MediaActionType.RemoveDownload)
    }
}
