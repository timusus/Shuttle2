package com.simplecityapps.shuttle.ui.screens.tageditor

import android.content.ContentUris
import android.content.Context
import android.content.IntentSender
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import com.simplecityapps.ktaglib.KTagLib
import com.simplecityapps.localmediaprovider.local.provider.TagLibProperty
import com.simplecityapps.localmediaprovider.local.provider.getAudioFile
import com.simplecityapps.localmediaprovider.local.provider.taglib.FileScanner
import com.simplecityapps.mediaprovider.TagReadFile
import com.simplecityapps.mediaprovider.TagReadGuard
import com.simplecityapps.mediaprovider.model.AudioFile
import com.simplecityapps.shuttle.di.ApplicationContext
import com.simplecityapps.shuttle.di.IoDispatcher
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.storage.documentIdForPath
import com.simplecityapps.shuttle.storage.externalStorageTreeFolder
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.Binds
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Inject
import java.io.File
import java.io.FileNotFoundException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import timber.log.Timber

/** The Android write-consent request: [TagEditorScreen]'s launcher casts back to this to get the [intentSender] it launches. */
class IntentSenderWriteConsent(val intentSender: IntentSender) : WriteConsent

/** Tag access through KTagLib, writing via the first route available: folder grant, then MediaStore with consent. */
class DeviceTagFileAccess @Inject constructor(
    @ApplicationContext private val context: Context,
    private val kTagLib: KTagLib,
    private val fileScanner: FileScanner,
    private val tagReadGuard: TagReadGuard,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : TagFileAccess {
    // A file TagLib crashed on is left unread, so the editor shows it as unreadable instead of crashing again
    override suspend fun read(song: Song): AudioFile? = tagReadGuard.read(tagReadFile(song), song.mediaProvider) {
        when (val target = target(song)) {
            is TagTarget.Document -> fileScanner.getAudioFile(context, kTagLib, target.uri)
            is TagTarget.Media -> readMedia(song, target.uri)
            null -> null
        }
    }

    override suspend fun writeConsent(songs: List<Song>): WriteConsent? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return null
        val uris = songs.mapNotNull { song -> (target(song) as? TagTarget.Media)?.uri }
        if (uris.isEmpty()) return null
        return IntentSenderWriteConsent(MediaStore.createWriteRequest(context.contentResolver, uris).intentSender)
    }

    override suspend fun write(
        song: Song,
        metadata: Map<String, List<String>>,
    ): Boolean {
        val target = target(song) ?: return false
        return tagReadGuard.read(tagReadFile(song), song.mediaProvider) { writeTags(song, target, metadata) } ?: false
    }

    private fun tagReadFile(song: Song) = TagReadFile(song.path, song.size, song.lastModified?.toEpochMilliseconds() ?: 0L)

    private suspend fun writeTags(
        song: Song,
        target: TagTarget,
        metadata: Map<String, List<String>>,
    ): Boolean {
        // KTagLib picks the tag format by the name's extension; a MediaStore URI's last segment is only its id
        val fileName = if (target is TagTarget.Media) File(song.path).name else target.uri.lastPathSegment
        return withContext(ioDispatcher) {
            try {
                // Read through its own descriptor, so the write starts from an untouched one
                val changes = if (metadata[TagLibProperty.Lyrics.key]?.isEmpty() == true) {
                    val fileKeys = context.contentResolver.openFileDescriptor(target.uri, "r")?.use { pfd -> kTagLib.getMetadata(pfd.fd, fileName)?.propertyMap?.keys }
                    metadata.clearingDescribedLyrics(fileKeys.orEmpty())
                } else {
                    metadata
                }
                context.contentResolver.openFileDescriptor(target.uri, "rw")?.use { pfd ->
                    kTagLib.writeMetadata(pfd.fd, changes, fileName)
                } ?: false
            } catch (e: IllegalStateException) {
                Timber.e(e, "Failed to update tags")
                false
            } catch (e: FileNotFoundException) {
                Timber.e(e, "Failed to update tags")
                false
            } catch (e: SecurityException) {
                Timber.e(e, "Failed to update tags")
                false
            }
        }
    }

    private sealed interface TagTarget {
        val uri: Uri

        data class Document(override val uri: Uri) : TagTarget

        data class Media(override val uri: Uri) : TagTarget
    }

    private suspend fun target(song: Song): TagTarget? = withContext(ioDispatcher) {
        if (song.path.startsWith("content://")) {
            return@withContext Uri.parse(song.path).takeIf { DocumentsContract.isDocumentUri(context, it) }?.let { TagTarget.Document(it) }
        }
        grantedDocumentUri(song.path)?.let { return@withContext TagTarget.Document(it) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) mediaUri(song.path)?.let { TagTarget.Media(it) } else null
    }

    /** [path] as a document under a folder S2 holds a write grant for, if any. */
    private fun grantedDocumentUri(path: String): Uri? {
        val primaryStoragePath = Environment.getExternalStorageDirectory().path
        return context.contentResolver.persistedUriPermissions
            .filter { it.isWritePermission }
            .firstNotNullOfOrNull { permission ->
                val treeUri = permission.uri
                val treeDocumentId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull() ?: return@firstNotNullOfOrNull null
                val treePath = externalStorageTreeFolder(treeUri.authority, treeDocumentId, primaryStoragePath) ?: return@firstNotNullOfOrNull null
                documentIdForPath(path, treeDocumentId, treePath)?.let { DocumentsContract.buildDocumentUriUsingTree(treeUri, it) }
            }
    }

    private fun mediaUri(path: String): Uri? = try {
        context.contentResolver.query(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.Audio.Media._ID),
            "${MediaStore.Audio.Media.DATA} = ?",
            arrayOf(path),
            null,
        )?.use { cursor -> if (cursor.moveToFirst()) ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cursor.getLong(0)) else null }
    } catch (e: SecurityException) {
        Timber.e(e, "Failed to find a song's MediaStore entry")
        null
    }

    private suspend fun readMedia(
        song: Song,
        uri: Uri,
    ): AudioFile? = withContext(ioDispatcher) {
        try {
            context.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
                kTagLib.getAudioFile(pfd.fd, song.path, File(song.path).name, song.lastModified?.toEpochMilliseconds() ?: 0L, song.size, song.mimeType)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The native tag parse can throw anything for a corrupt file
            Timber.e(e, "Failed to read the tags of song ${song.id}")
            null
        }
    }
}

/** Also empties the file's described lyrics, which would otherwise still be read once the plain tag is gone. */
internal fun Map<String, List<String>>.clearingDescribedLyrics(fileKeys: Set<String>): Map<String, List<String>> = this + fileKeys.filter { it.startsWith("${TagLibProperty.Lyrics.key}:") }.associateWith { emptyList() }

@BindingContainer
@ContributesTo(AppScope::class)
interface TagFileAccessModule {
    @Binds
    fun bindTagFileAccess(access: DeviceTagFileAccess): TagFileAccess
}
