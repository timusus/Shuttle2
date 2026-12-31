package com.simplecityapps.shuttle.ui.actions

import android.Manifest
import android.app.RecoverableSecurityException
import android.content.ContentUris
import android.content.Context
import android.content.IntentSender
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import com.simplecityapps.shuttle.di.ApplicationContext
import com.simplecityapps.shuttle.di.IoDispatcher
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.Song
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import timber.log.Timber

/**
 * Deletes songs' files through MediaStore and the system: one `MediaStore.createDeleteRequest` confirmation for the whole batch on
 * API 30+, a `RecoverableSecurityException` confirmation per song on API 29, a direct delete (with write access to
 * storage) before that. The activity's [SystemDeleteRequestReceiver] launches the confirmations it takes from [confirmations].
 */
@SingleIn(AppScope::class)
class SystemMediaStoreSongDeleter @Inject constructor(
    @ApplicationContext private val context: Context,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : MediaStoreSongDeleter {
    val confirmations = ConfirmationHandoff<IntentSender>()

    private val flow = MediaStoreDeleteFlow(
        edge = object : MediaStoreDeleteEdge {
            override fun uriFor(externalId: Long): Uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, externalId)

            // The "external" volume spans SD cards too, and createDeleteRequest takes its audio item URIs
            override suspend fun urisAt(path: String): List<Uri> = withContext(ioDispatcher) {
                val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                try {
                    context.contentResolver.query(
                        collection,
                        arrayOf(MediaStore.Audio.Media._ID, MediaStore.Audio.Media.DATA),
                        "${MediaStore.Audio.Media.DATA} = ?",
                        arrayOf(path),
                        null,
                    )?.use { cursor ->
                        buildList {
                            while (cursor.moveToNext()) {
                                // MediaStore compares paths ignoring case
                                if (cursor.getString(1) == path) add(ContentUris.withAppendedId(collection, cursor.getLong(0)))
                            }
                        }
                    }.orEmpty()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.e(e, "Failed to find a file to delete in MediaStore")
                    emptyList()
                }
            }

            override suspend fun fileExists(path: String): Boolean = withContext(ioDispatcher) { File(path).exists() }

            @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
            override fun createDeleteRequest(uris: List<Uri>): IntentSender = MediaStore.createDeleteRequest(context.contentResolver, uris).intentSender

            override fun hasWriteAccess() = ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

            override suspend fun deleteDirect(uri: Uri): DirectDelete = withContext(ioDispatcher) {
                try {
                    if (context.contentResolver.delete(uri, null, null) > 0) DirectDelete.Deleted else DirectDelete.Failed
                } catch (e: SecurityException) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && e is RecoverableSecurityException) {
                        DirectDelete.NeedsConfirmation(e.userAction.actionIntent.intentSender)
                    } else {
                        Timber.e(e, "Not permitted to delete $uri")
                        DirectDelete.Failed
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.e(e, "Failed to delete $uri")
                    DirectDelete.Failed
                }
            }
        },
        sdkInt = Build.VERSION.SDK_INT,
        confirmations = confirmations,
    )

    override suspend fun delete(
        songs: List<Song>,
        callerActive: () -> Boolean,
    ): MediaStoreDeletion = flow.delete(songs, callerActive)
}

internal sealed interface DirectDelete {
    data object Deleted : DirectDelete

    data object Failed : DirectDelete

    /** API 29: the user can grant this one delete through [intentSender]. */
    data class NeedsConfirmation(val intentSender: IntentSender) : DirectDelete
}

/** The platform calls behind [MediaStoreDeleteFlow]. */
internal interface MediaStoreDeleteEdge {
    fun uriFor(externalId: Long): Uri

    /** The audio rows of the file at exactly [path]; empty if there's none or MediaStore can't be queried. */
    suspend fun urisAt(path: String): List<Uri>

    suspend fun fileExists(path: String): Boolean

    fun createDeleteRequest(uris: List<Uri>): IntentSender

    fun hasWriteAccess(): Boolean

    suspend fun deleteDirect(uri: Uri): DirectDelete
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
        // A song without exactly one MediaStore row isn't deleted, but doesn't hold up the rest
        val uris = songs.mapNotNull { song -> uriOf(song)?.let { song to it } }
        if (uris.isEmpty()) return MediaStoreDeletion(emptySet())
        if (sdkInt >= Build.VERSION_CODES.R) {
            // All or nothing: the user accepts or declines the whole batch
            var unanswered = false
            val accepted = try {
                confirmations.confirm(edge.createDeleteRequest(uris.map { it.second })) { unanswered = true }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.e(e, "Failed to delete ${uris.size} MediaStore songs")
                unanswered = true
                false
            }
            return when {
                // The system reports success even for files it couldn't remove
                accepted -> MediaStoreDeletion(uris.map { it.first }.filterTo(mutableSetOf()) { !edge.fileExists(it.path) })

                unanswered -> MediaStoreDeletion(emptySet())

                else -> MediaStoreDeletion(emptySet(), declined = uris.mapTo(mutableSetOf()) { it.first })
            }
        }
        if (sdkInt <= Build.VERSION_CODES.P && !edge.hasWriteAccess()) {
            Timber.w("Not deleting ${uris.size} MediaStore songs without write access to storage")
            return MediaStoreDeletion(emptySet())
        }
        val deleted = mutableSetOf<Song>()
        val declined = mutableSetOf<Song>()
        for ((index, entry) in uris.withIndex()) {
            val (song, uri) = entry
            // A failed delete moves on to the next song; a declined prompt, or a screen gone, ends the batch
            var stop = !callerActive()
            if (!stop) {
                var result = edge.deleteDirect(uri)
                if (result is DirectDelete.NeedsConfirmation) {
                    var unanswered = false
                    if (confirmations.confirm(result.intentSender) { unanswered = true }) {
                        result = edge.deleteDirect(uri)
                    } else {
                        stop = !unanswered
                    }
                }
                // MediaStore can drop a row and leave its file, on an SD card say
                if (result == DirectDelete.Deleted && !edge.fileExists(song.path)) deleted += song
            }
            if (stop) {
                uris.drop(index).mapTo(declined) { it.first }
                break
            }
        }
        return MediaStoreDeletion(deleted, declined)
    }

    private suspend fun uriOf(song: Song): Uri? = if (song.mediaProvider == MediaProviderType.MediaStore) {
        song.externalId?.toLongOrNull()?.let(edge::uriFor)
    } else {
        edge.urisAt(song.path).singleOrNull()
    }
}

@BindingContainer
@ContributesTo(AppScope::class)
abstract class MediaStoreSongDeleterModule {
    @Binds
    abstract fun bindMediaStoreSongDeleter(deleter: SystemMediaStoreSongDeleter): MediaStoreSongDeleter
}
