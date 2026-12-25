package com.simplecityapps.playback.engine

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.OperationCanceledException
import android.provider.MediaStore
import java.io.File
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException

/** What [SongUriResolver] asks this device about a song it opens from a file. */
interface DeviceAudio {
    /** The MediaStore row of the file at [path], which the audio permission covers; null if there's none to open it by. */
    fun contentUri(path: String): Uri?

    /** Whether the file at [path] needs a permission to read the device's music that the app doesn't have. */
    fun lacksAccess(path: String): Boolean

    /** No MediaStore: every song opens from its file. */
    object None : DeviceAudio {
        override fun contentUri(path: String): Uri? = null

        override fun lacksAccess(path: String): Boolean = false
    }
}

class MediaStoreDeviceAudio(private val context: Context) : DeviceAudio {
    // The external collection spans every shared volume, SD cards included.
    override fun contentUri(path: String): Uri? {
        if (isAppFile(path)) return null
        val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        return try {
            context.contentResolver.query(collection, arrayOf(MediaStore.Audio.Media._ID), "${MediaStore.Audio.Media.DATA} = ?", arrayOf(path), null)
                ?.use { cursor -> if (cursor.moveToFirst()) ContentUris.withAppendedId(collection, cursor.getLong(0)) else null }
        } catch (e: CancellationException) {
            throw e
        } catch (e: OperationCanceledException) {
            throw e
        } catch (e: RuntimeException) {
            // A provider that refuses or fails the query leaves the file to try.
            null
        }
    }

    override fun lacksAccess(path: String): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
        return !isAppFile(path) && context.checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED
    }

    /** Whether [path] is in the app's own storage, which it reads without a permission. */
    private fun isAppFile(path: String): Boolean {
        @Suppress("DEPRECATION") // externalMediaDirs is still the app's own folder
        val directories = listOf(context.dataDir) + context.getExternalFilesDirs(null).map { it?.parentFile } + context.externalMediaDirs
        val file = File(path).canonicalFile
        return directories.filterNotNull().any { file.startsWith(it.canonicalFile) }
    }
}

/** A device song couldn't be opened because the app may not read the device's music. It carries no cause, which would name the file. */
class MusicAccessException : IOException("No access to the device's music")

/** Whether this, or anything that caused it, is a [MusicAccessException]. */
fun Throwable.isMusicAccessFailure(): Boolean = generateSequence(this) { it.cause }.any { it is MusicAccessException }
