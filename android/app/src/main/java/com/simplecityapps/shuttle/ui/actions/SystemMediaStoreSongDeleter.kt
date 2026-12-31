package com.simplecityapps.shuttle.ui.actions

import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import com.simplecityapps.shuttle.di.ApplicationContext
import com.simplecityapps.shuttle.di.IoDispatcher
import com.simplecityapps.shuttle.model.Song
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import timber.log.Timber

/**
 * Deletes songs' files through MediaStore and the system: a `MediaStore.createDeleteRequest` confirmation per 2000 files on
 * API 30+, a `RecoverableSecurityException` confirmation per file on API 29, and before that a delete of the file and then its
 * row (with write access to storage).The activity's [SystemDeleteRequestReceiver] launches the confirmations it takes from [confirmations].
 */
@SingleIn(AppScope::class)
class SystemMediaStoreSongDeleter @Inject constructor(
    @ApplicationContext context: Context,
    @IoDispatcher ioDispatcher: CoroutineDispatcher,
) : MediaStoreSongDeleter {
    val confirmations = ConfirmationHandoff<IntentSender>()

    private val flow = MediaStoreDeleteFlow(
        edge = SystemMediaStoreDeleteEdge(context, ioDispatcher),
        sdkInt = Build.VERSION.SDK_INT,
        confirmations = confirmations,
    )

    override suspend fun delete(
        songs: List<Song>,
        callerActive: () -> Boolean,
    ): MediaStoreDeletion = flow.delete(songs, callerActive)
}

/** Maps a batch of songs onto the API level's delete mechanism; see [SystemMediaStoreSongDeleter]. */
internal class MediaStoreDeleteFlow(
    private val edge: MediaStoreDeleteEdge,
    private val sdkInt: Int,
    private val confirmations: ConfirmationHandoff<IntentSender>,
) {
    suspend fun delete(
        songs: List<Song>,
        callerActive: () -> Boolean,
    ): MediaStoreDeletion {
        // Songs sharing a file are one delete. Without the file and exactly one row nothing is attempted, but the rest goes on.
        // The row is found by path: MediaStore can rebuild its index and give a stored id to another file.
        val files = songs.groupBy { it.path }.mapNotNull { (path, sharing) ->
            if (!edge.fileExists(path)) return@mapNotNull null
            edge.urisAt(path).singleOrNull()?.let { FileToDelete(path, it, sharing) }
        }
        return when {
            files.isEmpty() -> MediaStoreDeletion(emptySet())

            sdkInt >= Build.VERSION_CODES.R -> requestDelete(files, callerActive)

            sdkInt <= Build.VERSION_CODES.P && !edge.hasWriteAccess() -> {
                Timber.w("Not deleting ${files.size} files without write access to storage")
                MediaStoreDeletion(emptySet())
            }

            else -> deleteEach(files, callerActive)
        }
    }

    private class FileToDelete(val path: String, val uri: Uri, val songs: List<Song>)

    // A missing file on an ejected card is only out of sight
    private suspend fun isDeleted(path: String) = !edge.fileExists(path) && edge.isMounted(path)

    private suspend fun requestDelete(
        files: List<FileToDelete>,
        callerActive: () -> Boolean,
    ): MediaStoreDeletion {
        val chunks = files.chunked(MAX_URIS_PER_REQUEST)
        val deleted = mutableSetOf<Song>()
        fun declinedFrom(index: Int) = MediaStoreDeletion(deleted, chunks.drop(index).flatten().flatMap { it.songs }.toSet())
        for ((index, chunk) in chunks.withIndex()) {
            // The first request is shown even so, as the user has just confirmed it
            if (index > 0 && !callerActive()) return declinedFrom(index)
            var unanswered = false
            val accepted = try {
                confirmations.confirm(edge.createDeleteRequest(chunk.map { it.uri })) { unanswered = true }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Failed to delete ${chunk.size} files")
                unanswered = true
                false
            }
            if (!accepted) {
                // Either way no later chunk is asked for
                return if (unanswered) MediaStoreDeletion(deleted) else declinedFrom(index)
            }
            // The system reports success even for files it couldn't remove
            chunk.filter { isDeleted(it.path) }.flatMapTo(deleted) { it.songs }
        }
        return MediaStoreDeletion(deleted)
    }

    private suspend fun deleteEach(
        files: List<FileToDelete>,
        callerActive: () -> Boolean,
    ): MediaStoreDeletion {
        val deleted = mutableSetOf<Song>()
        val declined = mutableSetOf<Song>()
        for ((index, file) in files.withIndex()) {
            // A failed delete moves on to the next file; a declined prompt, or a screen gone, ends the batch
            var stop = !callerActive()
            if (!stop) {
                if (sdkInt <= Build.VERSION_CODES.P) {
                    // MediaProvider only unlinks image and video files here, so the file goes first and then its row
                    if (edge.deleteFile(file.path) && isDeleted(file.path)) {
                        edge.deleteDirect(file.uri)
                        deleted += file.songs
                    }
                } else {
                    var result = edge.deleteDirect(file.uri)
                    if (result is DirectDelete.NeedsConfirmation) {
                        var unanswered = false
                        if (confirmations.confirm(result.intentSender) { unanswered = true }) {
                            result = edge.deleteDirect(file.uri)
                        } else {
                            stop = !unanswered
                        }
                    }
                    // MediaStore can drop a row and leave its file, on an SD card say
                    if (result == DirectDelete.Deleted && isDeleted(file.path)) deleted += file.songs
                }
            }
            if (stop) {
                files.drop(index).flatMapTo(declined) { it.songs }
                break
            }
        }
        return MediaStoreDeletion(deleted, declined)
    }

    private companion object {
        /** `createDeleteRequest` throws above this. */
        const val MAX_URIS_PER_REQUEST = 2000
    }
}

@BindingContainer
@ContributesTo(AppScope::class)
abstract class MediaStoreSongDeleterModule {
    @Binds
    abstract fun bindMediaStoreSongDeleter(deleter: SystemMediaStoreSongDeleter): MediaStoreSongDeleter
}
