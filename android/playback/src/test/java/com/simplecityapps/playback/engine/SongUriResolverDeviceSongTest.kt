package com.simplecityapps.playback.engine

import android.Manifest
import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.provider.MediaStore
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import com.simplecityapps.playback.exoplayer.MediaResolver
import com.simplecityapps.playback.fakes.testSong
import com.simplecityapps.playback.queue.QueueEntry
import com.simplecityapps.playback.queue.uri
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.Song
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.Dispatchers
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowContentResolver

// Robolectric: real android.net.Uri, content resolver and permissions
@RunWith(RobolectricTestRunner::class)
class SongUriResolverDeviceSongTest {
    private val context = RuntimeEnvironment.getApplication()
    private val path = "/storage/emulated/0/Music/a.mp3"
    private val tagLibSong = testSong(7, path = path)
    private val mediaStoreSong = tagLibSong.copy(mediaProvider = MediaProviderType.MediaStore, externalId = "7")
    private val row = Uri.parse("content://media/external/audio/media/42")
    private val file = Uri.parse("file://$path")

    /** What the device can open: none of a song's URIs until a test says so. */
    private val readable = mutableSetOf<Uri>()
    private val media = FakeMediaProvider()

    /** What the last successful open opened, which the data source doesn't report. */
    private var opened: Uri? = null

    private val dataSource =
        SongUriResolver(MediaResolver { _, _ -> error("A device song needs no resolving") }, Dispatchers.Unconfined, MediaStoreDeviceAudio(context))
            .dataSourceFactory { DeviceDataSource() }
            .createDataSource()

    @Before
    fun setUp() {
        ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY, media)
        shadowOf(context).grantPermissions(Manifest.permission.READ_MEDIA_AUDIO)
        media.rows[path] = 42
    }

    @Test
    fun `a TagLib song whose file can't be read opens through its row`() {
        readable += row

        open(tagLibSong) shouldBe row
    }

    @Test
    fun `a MediaStore song whose file can't be read opens through its row`() {
        readable += row

        open(mediaStoreSong) shouldBe row
    }

    @Test
    fun `a song opened through its row still reports its file`() {
        readable += row

        open(tagLibSong)

        dataSource.uri shouldBe file
    }

    @Test
    fun `a file with no row opens as it is`() {
        media.rows.clear()
        readable += listOf(row, file)

        open(tagLibSong) shouldBe file
    }

    @Test
    fun `a row that can't be opened falls back to the file`() {
        readable += file

        open(tagLibSong) shouldBe file
    }

    @Test
    fun `a media provider that throws falls back to the file`() {
        media.failure = IllegalStateException("Volume not found")
        readable += listOf(row, file)

        open(tagLibSong) shouldBe file
    }

    @Test
    fun `cancelling the lookup isn't taken for a missing row`() {
        media.failure = CancellationException()
        readable += file

        runCatching { open(tagLibSong) }.exceptionOrNull().shouldBeInstanceOf<CancellationException>()
    }

    @Test
    fun `a file in app storage isn't looked up`() {
        listOf(context.filesDir, context.getExternalFilesDir(null)!!).forEach { directory ->
            val own = File(directory, "a.mp3")
            media.rows[own.path] = 42
            readable += listOf(row, Uri.fromFile(own))

            open(testSong(8, path = own.path)) shouldBe Uri.fromFile(own)
            dataSource.close()
        }
    }

    @Test
    fun `a missing file in app storage doesn't ask for the audio permission`() {
        shadowOf(context).denyPermissions(Manifest.permission.READ_MEDIA_AUDIO)

        runCatching { open(testSong(8, path = File(context.filesDir, "a.mp3").path)) }.exceptionOrNull().shouldBeInstanceOf<FileNotFoundException>()
    }

    @Test
    fun `a TagLib song that can't be opened without the audio permission says access is missing`() {
        shadowOf(context).denyPermissions(Manifest.permission.READ_MEDIA_AUDIO)
        media.failure = SecurityException()

        runCatching { open(tagLibSong) }.exceptionOrNull().shouldBeInstanceOf<MusicAccessException>()
    }

    @Test
    fun `a file that can't be opened despite the audio permission keeps its own error`() {
        media.rows.clear()

        runCatching { open(tagLibSong) }.exceptionOrNull().shouldBeInstanceOf<FileNotFoundException>()
    }

    /** Opens [song] as its queue item does, with the path as the cache key, and returns what was opened. */
    private fun open(song: Song): Uri? {
        dataSource.open(DataSpec.Builder().setUri(QueueEntry(1, song).uri()).setKey(song.path).build())
        return opened
    }

    /** MediaStore's audio rows, found by their file path. */
    private class FakeMediaProvider : ContentProvider() {
        val rows = mutableMapOf<String, Long>()
        var failure: RuntimeException? = null

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor {
            failure?.let { throw it }
            check(uri == MediaStore.Audio.Media.EXTERNAL_CONTENT_URI && selection == "${MediaStore.Audio.Media.DATA} = ?")
            return MatrixCursor(arrayOf(MediaStore.Audio.Media._ID)).apply {
                rows[selectionArgs!!.single()]?.let { id -> addRow(arrayOf<Any>(id)) }
            }
        }

        override fun onCreate(): Boolean = true

        override fun getType(uri: Uri): String? = null

        override fun insert(uri: Uri, values: ContentValues?): Uri? = null

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }

    private inner class DeviceDataSource : DataSource {
        private var uri: Uri? = null

        override fun addTransferListener(transferListener: TransferListener) = Unit

        override fun open(dataSpec: DataSpec): Long {
            check(uri == null) { "Opened again without being closed" }
            uri = dataSpec.uri
            if (dataSpec.uri !in readable) throw FileNotFoundException("open failed: EACCES")
            opened = dataSpec.uri
            return C.LENGTH_UNSET.toLong()
        }

        override fun read(
            buffer: ByteArray,
            offset: Int,
            length: Int
        ): Int = throw IOException("Nothing to read")

        override fun getUri(): Uri? = uri

        override fun close() {
            uri = null
        }
    }
}
