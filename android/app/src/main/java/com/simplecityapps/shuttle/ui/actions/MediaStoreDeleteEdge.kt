package com.simplecityapps.shuttle.ui.actions

import android.Manifest
import android.app.RecoverableSecurityException
import android.content.ContentUris
import android.content.Context
import android.content.IntentSender
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import java.io.File
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext
import timber.log.Timber

internal sealed interface DirectDelete {
    data object Deleted : DirectDelete

    data object Failed : DirectDelete

    /** API 29: the user can grant this one delete through [intentSender]. */
    data class NeedsConfirmation(val intentSender: IntentSender) : DirectDelete
}

/** The platform calls behind [MediaStoreDeleteFlow]. */
internal interface MediaStoreDeleteEdge {
    /** The audio rows of the file at exactly [path]; empty if there's none or MediaStore can't be queried. */
    suspend fun urisAt(path: String): List<Uri>

    suspend fun fileExists(path: String): Boolean

    /** Whether the storage holding [path] is there to be written to; a missing file means nothing otherwise. */
    suspend fun isMounted(path: String): Boolean

    /** Unlinks the file at [path], returning whether it did. */
    suspend fun deleteFile(path: String): Boolean

    fun createDeleteRequest(uris: List<Uri>): IntentSender

    fun hasWriteAccess(): Boolean

    suspend fun deleteDirect(uri: Uri): DirectDelete
}

internal class SystemMediaStoreDeleteEdge(
    private val context: Context,
    private val ioDispatcher: CoroutineDispatcher,
) : MediaStoreDeleteEdge {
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

    override suspend fun isMounted(path: String): Boolean = withContext(ioDispatcher) { Environment.getExternalStorageState(File(path)) == Environment.MEDIA_MOUNTED }

    override suspend fun deleteFile(path: String): Boolean = withContext(ioDispatcher) {
        try {
            File(path).let { it.isFile && it.delete() }
        } catch (e: SecurityException) {
            Timber.e(e, "Not permitted to delete a file")
            false
        }
    }

    @RequiresApi(Build.VERSION_CODES.R)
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
}
