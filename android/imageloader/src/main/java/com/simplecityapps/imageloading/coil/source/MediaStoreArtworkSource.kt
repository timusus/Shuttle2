package com.simplecityapps.imageloading.coil.source

import android.content.ContentUris
import android.content.Context
import android.os.Build
import androidx.annotation.RequiresApi
import com.simplecityapps.imageloading.coil.ArtworkSource
import com.simplecityapps.mediaprovider.repository.songs.SongRepository
import com.simplecityapps.shuttle.mediastore.mediaStoreAudioUri
import com.simplecityapps.shuttle.model.Album
import com.simplecityapps.shuttle.model.Song
import java.io.InputStream

/**
 * MediaStore's audio thumbnail for a song on a plain file path (see [openMediaStoreAudioThumbnail]). Registered on Android 13+,
 * where the app can't list folder images, after the embedded source, which reads embedded art at full size.
 */
@RequiresApi(Build.VERSION_CODES.Q)
internal class MediaStoreSongArtworkSource(
    private val context: Context
) : ArtworkSource.Local<Song> {
    override fun handles(model: Song): Boolean = model.deviceFilePath != null

    override suspend fun open(model: Song): InputStream? = model.deviceFilePath?.let { path -> context.openThumbnailAt(path) }
}

/** Folder art for an on-device album on Android 13+, via the audio thumbnail of the album's first song on a plain file path. */
@RequiresApi(Build.VERSION_CODES.Q)
internal class MediaStoreAlbumArtworkSource(
    private val context: Context,
    private val songRepository: SongRepository
) : ArtworkSource.Local<Album> {
    override fun handles(model: Album): Boolean = model.mediaProviders.any { provider -> !provider.remote }

    override suspend fun open(model: Album): InputStream? = songRepository.songsOf(model)
        .firstNotNullOfOrNull { song -> song.deviceFilePath }
        ?.let { path -> context.openThumbnailAt(path) }
}

@RequiresApi(Build.VERSION_CODES.Q)
private fun Context.openThumbnailAt(path: String): InputStream? = contentResolver.mediaStoreAudioUri(path)
    ?.let { uri -> contentResolver.openMediaStoreAudioThumbnail(ContentUris.parseId(uri)) }
