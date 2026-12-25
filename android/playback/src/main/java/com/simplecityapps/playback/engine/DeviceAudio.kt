package com.simplecityapps.playback.engine

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import java.io.IOException

/** What [SongUriResolver] asks this device about a song it opens through MediaStore. */
interface DeviceAudio {
    /** Whether the row at [uri] is still the file at [path]: a rescan can give a row's id to another file. */
    fun isRowFor(uri: Uri, path: String): Boolean

    /** Whether the app may read the device's music. */
    fun hasAccess(): Boolean

    /** No MediaStore: every song opens from its file. */
    object None : DeviceAudio {
        override fun isRowFor(uri: Uri, path: String): Boolean = false

        override fun hasAccess(): Boolean = true
    }
}

class MediaStoreDeviceAudio(private val context: Context) : DeviceAudio {
    override fun isRowFor(uri: Uri, path: String): Boolean = try {
        context.contentResolver.query(uri, arrayOf(MediaStore.Audio.Media.DATA), null, null, null)
            ?.use { cursor -> cursor.moveToFirst() && cursor.getString(0) == path } == true
    } catch (e: SecurityException) {
        // Up to Android 9 the query itself is refused without access.
        false
    } catch (e: IllegalArgumentException) {
        false
    }

    override fun hasAccess(): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
        return context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    }
}

/** A device song couldn't be opened because the app may not read the device's music. It carries no cause, which would name the file. */
class MusicAccessException : IOException("No access to the device's music")

/** Whether this, or anything that caused it, is a [MusicAccessException]. */
fun Throwable.isMusicAccessFailure(): Boolean = generateSequence(this) { it.cause }.any { it is MusicAccessException }
