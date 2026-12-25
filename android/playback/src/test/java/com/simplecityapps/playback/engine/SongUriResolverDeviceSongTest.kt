package com.simplecityapps.playback.engine

import android.net.Uri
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
import java.io.FileNotFoundException
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// Robolectric: real android.net.Uri
@RunWith(RobolectricTestRunner::class)
class SongUriResolverDeviceSongTest {
    private val path = "/storage/emulated/0/Music/a.mp3"
    private val song = testSong(7, path = path).copy(mediaProvider = MediaProviderType.MediaStore, externalId = "42")
    private val row = Uri.parse("content://media/external/audio/media/42")
    private val file = Uri.parse("file://$path")

    /** What the device can open: none of a song's URIs until a test says so. */
    private val readable = mutableSetOf<Uri>()
    private var rowPath: String? = path
    private var granted = true

    private val deviceAudio =
        object : DeviceAudio {
            override fun isRowFor(uri: Uri, path: String): Boolean = uri == row && path == rowPath

            override fun hasAccess(): Boolean = granted
        }

    private val dataSource =
        SongUriResolver(MediaResolver { _, _ -> error("A device song needs no resolving") }, Dispatchers.Unconfined, deviceAudio)
            .dataSourceFactory { DeviceDataSource() }
            .createDataSource()

    @Test
    fun `a song whose file can't be read opens through MediaStore`() {
        readable += row

        open(song) shouldBe row
    }

    @Test
    fun `a row id that now names another file opens the song's own file`() {
        rowPath = "/storage/emulated/0/Music/other.mp3"
        readable += listOf(row, file)

        open(song) shouldBe file
    }

    @Test
    fun `a row with no file behind it falls back to the song's file`() {
        readable += file

        open(song) shouldBe file
    }

    @Test
    fun `a song that can't be opened without the audio permission says access is missing`() {
        granted = false
        rowPath = null

        runCatching { open(song) }.exceptionOrNull().shouldBeInstanceOf<MusicAccessException>()
    }

    @Test
    fun `a file that can't be opened despite the audio permission keeps its own error`() {
        runCatching { open(song) }.exceptionOrNull().shouldBeInstanceOf<FileNotFoundException>()
    }

    @Test
    fun `a song from another provider opens its file`() {
        val other = testSong(8, path = path)
        readable += listOf(row, file)

        open(other) shouldBe file
    }

    /** Opens [song] as its queue item does, with the path as the cache key, and returns what was opened. */
    private fun open(song: Song): Uri? {
        dataSource.open(DataSpec.Builder().setUri(QueueEntry(1, song).uri()).setKey(song.path).build())
        return dataSource.uri
    }

    private inner class DeviceDataSource : DataSource {
        private var opened: Uri? = null

        override fun addTransferListener(transferListener: TransferListener) = Unit

        override fun open(dataSpec: DataSpec): Long {
            check(opened == null) { "Opened again without being closed" }
            opened = dataSpec.uri
            if (dataSpec.uri !in readable) throw FileNotFoundException("open failed: EACCES")
            return C.LENGTH_UNSET.toLong()
        }

        override fun read(
            buffer: ByteArray,
            offset: Int,
            length: Int
        ): Int = throw IOException("Nothing to read")

        override fun getUri(): Uri? = opened

        override fun close() {
            opened = null
        }
    }
}
