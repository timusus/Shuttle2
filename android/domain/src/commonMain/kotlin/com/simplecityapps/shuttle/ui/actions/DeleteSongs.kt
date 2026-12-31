package com.simplecityapps.shuttle.ui.actions

import com.simplecityapps.mediaprovider.repository.songs.SongRepository
import com.simplecityapps.playback.queue.QueueOperations
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.Song
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.withContext

/**
 * Deletes a selection's song files, then removes each deleted song from the library and the queue. Only songs that
 * [Song.canBeDeleted] are attempted; the rest are reported as failed. There's no undo, so callers confirm first.
 */
@Inject
class DeleteSongs(
    private val songRepository: SongRepository,
    private val queueOperations: QueueOperations,
    private val resolveSongs: ResolveSongs,
    private val fileDeleter: SongFileDeleter,
    private val mediaStoreDeleter: MediaStoreSongDeleter,
) {
    /** A song in neither list was one the user declined to delete. */
    data class Result(val deleted: List<Song>, val failed: List<Song>, val declined: List<Song> = emptyList())

    // Finishes the delete in progress even if the caller goes away: the system may already be showing its delete dialog,
    // and files the user deletes there must leave the library too. It just asks no further per-song confirmations.
    suspend operator fun invoke(selection: MediaSelection): Result {
        val caller = currentCoroutineContext()[Job]
        return withContext(NonCancellable) { delete(selection) { caller?.isActive != false } }
    }

    private suspend fun delete(
        selection: MediaSelection,
        callerActive: () -> Boolean,
    ): Result {
        val songs = resolveSongs(selection)
        // A plain file path isn't a document URI, so only MediaStore can delete it
        val (mediaStoreSongs, otherSongs) = songs.filter { it.canBeDeleted() }
            .partition { it.mediaProvider == MediaProviderType.MediaStore || it.path.startsWith("/") }
        // MediaStore songs go to the deleter together, so the system can confirm the whole batch at once
        val mediaStore = if (mediaStoreSongs.isEmpty()) MediaStoreDeletion(emptySet()) else mediaStoreDeleter.delete(mediaStoreSongs, callerActive)
        val deleted = mediaStoreSongs.filter { it in mediaStore.deleted } + otherSongs.filter { fileDeleter.delete(it) }
        val declined = mediaStoreSongs.filter { it in mediaStore.declined }
        val failed = songs.filter { it !in deleted && it !in declined }
        deleted.forEach { songRepository.remove(it) }
        if (deleted.isNotEmpty()) {
            val ids = deleted.mapTo(mutableSetOf()) { it.id }
            queueOperations.remove(queueOperations.getQueue().filter { it.song.id in ids })
        }
        return Result(deleted, failed, declined)
    }
}

/** What became of a batch: a song in neither set couldn't be deleted. */
data class MediaStoreDeletion(val deleted: Set<Song>, val declined: Set<Song> = emptySet())

/**
 * Deletes files through MediaStore, which the app implements with the system's delete confirmation; the user may decline
 * it. Each song is found by its file path, never a stored id: MediaStore may have given that to another file since.
 */
fun interface MediaStoreSongDeleter {
    /**
     * Deletes song by song where the system confirms each one, stopping before the next song once [callerActive] is false.
     *
     * @return the songs whose files are gone, and those the user declined or was never asked about.
     */
    suspend fun delete(
        songs: List<Song>,
        callerActive: () -> Boolean,
    ): MediaStoreDeletion
}

/** Deletes a song's file; the app implements it with the Storage Access Framework. */
fun interface SongFileDeleter {
    /** @return true if the file is gone. Runs off the main thread itself. */
    suspend fun delete(song: Song): Boolean
}
