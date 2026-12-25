package com.simplecityapps.imageloading.coil.source

import android.content.ContentResolver
import android.content.ContentUris
import android.graphics.Point
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.Song
import java.io.InputStream

/**
 * Whether the directory loaders can see the images next to songs from these providers. A SAF tree grant covers every file,
 * but on Android 13+ the app holds only READ_MEDIA_AUDIO, and shared storage listings leave images out, so for songs on a
 * plain file path the folder art comes from a folder grant or [openMediaStoreAudioThumbnail] instead.
 */
internal fun canListFolderImages(
    mediaProviders: Collection<MediaProviderType>,
    sharedStorageListsImages: Boolean
): Boolean = sharedStorageListsImages || mediaProviders.any { provider -> provider != MediaProviderType.MediaStore }

/** The song's plain file path, when it's on this device and isn't reached through a `content://` URI. */
internal val Song.deviceFilePath: String? get() = path.takeIf { !mediaProvider.remote && it.startsWith("/") }

/**
 * MediaStore's thumbnail for an audio row: the song's embedded art, otherwise an image in its folder. MediaProvider builds it
 * with ThumbnailUtils.createAudioThumbnail, using its own storage access, so it finds folder art the app can't list.
 *
 * This is the call ContentResolver.loadThumbnail makes, left encoded so Coil decodes and caches it like other artwork.
 * MediaProvider sizes the thumbnail itself (half the display's shorter edge), whatever size is asked for.
 */
@RequiresApi(Build.VERSION_CODES.Q)
internal fun ContentResolver.openMediaStoreAudioThumbnail(mediaStoreId: Long): InputStream? {
    val uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, mediaStoreId)
    val options = Bundle().apply { putParcelable(ContentResolver.EXTRA_SIZE, Point(THUMBNAIL_SIZE, THUMBNAIL_SIZE)) }
    // Failures (no art is a FileNotFoundException) are left to throw, so the fetcher can log why
    return openTypedAssetFile(uri, "image/*", options, null)?.createInputStream()
}

private const val THUMBNAIL_SIZE = 1024
