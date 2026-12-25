package com.simplecityapps.shuttle.mediastore

import android.content.ContentResolver
import android.content.ContentUris
import android.net.Uri
import android.os.OperationCanceledException
import android.provider.MediaStore
import kotlin.coroutines.cancellation.CancellationException

/** The MediaStore audio row of the file at [path]; null if there's none, or the query is refused or fails. */
fun ContentResolver.mediaStoreAudioUri(path: String): Uri? {
    // The external collection spans every shared volume, SD cards included.
    val collection = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
    return try {
        query(collection, arrayOf(MediaStore.Audio.Media._ID), "${MediaStore.Audio.Media.DATA} = ?", arrayOf(path), null)
            ?.use { cursor -> if (cursor.moveToFirst()) ContentUris.withAppendedId(collection, cursor.getLong(0)) else null }
    } catch (e: CancellationException) {
        throw e
    } catch (e: OperationCanceledException) {
        throw e
    } catch (e: RuntimeException) {
        null
    }
}
