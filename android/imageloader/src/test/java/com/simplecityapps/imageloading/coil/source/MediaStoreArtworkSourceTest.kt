package com.simplecityapps.imageloading.coil.source

import android.content.res.AssetFileDescriptor
import android.os.ParcelFileDescriptor
import com.simplecityapps.shuttle.model.MediaProviderType
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Which songs the MediaStore thumbnail sources serve, and the row each asks for. */
@RunWith(RobolectricTestRunner::class)
class MediaStoreArtworkSourceTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val context = RuntimeEnvironment.getApplication()

    private val documentPath = "content://com.android.externalstorage.documents/tree/primary%3AMusic/document/primary%3AMusic%2Fsong.mp3"

    @Before
    fun setUp() {
        FakeMediaAudioProvider.register()
        val file = tempFolder.newFile().apply { writeBytes("art".toByteArray()) }
        FakeMediaAudioProvider.behavior = { AssetFileDescriptor(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY), 0, file.length()) }
        FakeMediaAudioProvider.rows["/music/a.mp3"] = 7
        FakeMediaAudioProvider.rows["/music/b.mp3"] = 8
    }

    @Test
    fun `a song's art is the thumbnail of the MediaStore row at its path, whichever scanner found it`() = runTest {
        val source = MediaStoreSongArtworkSource(context)

        listOf(
            createSong(MediaProviderType.Shuttle, externalId = null, path = "/music/a.mp3"),
            createSong(MediaProviderType.MediaStore, externalId = "99", path = "/music/b.mp3")
        ).forEach { song ->
            source.handles(song) shouldBe true
            source.open(song) shouldNotBe null
        }

        FakeMediaAudioProvider.requestedIds shouldBe listOf(7L, 8L)
    }

    @Test
    fun `a file MediaStore has no row for has no thumbnail`() = runTest {
        MediaStoreSongArtworkSource(context).open(createSong(MediaProviderType.Shuttle, externalId = null, path = "/music/unscanned.mp3")) shouldBe null

        FakeMediaAudioProvider.requestedIds shouldBe emptyList()
    }

    @Test
    fun `document paths and remote songs are not handled or looked up`() = runTest {
        val source = MediaStoreSongArtworkSource(context)

        listOf(
            createSong(MediaProviderType.Shuttle, externalId = null, path = documentPath),
            // A file opened from another app
            createSong(MediaProviderType.MediaStore, externalId = null, path = "content://other.app/song.mp3"),
            createSong(MediaProviderType.Jellyfin, externalId = "remote", path = "/music/a.mp3")
        ).forEach { song ->
            source.handles(song) shouldBe false
            source.open(song) shouldBe null
        }

        FakeMediaAudioProvider.queriedPaths shouldBe emptyList()
    }

    @Test
    fun `an album from Shuttle's scanner gets its first file's thumbnail, skipping songs without a file path`() = runTest {
        val songs =
            listOf(
                createSong(MediaProviderType.Jellyfin, externalId = "remote", path = "/music/b.mp3"),
                createSong(MediaProviderType.Shuttle, externalId = null, path = documentPath),
                createSong(MediaProviderType.Shuttle, externalId = null, path = "/music/a.mp3"),
                createSong(MediaProviderType.Shuttle, externalId = null, path = "/music/b.mp3")
            )
        val source = MediaStoreAlbumArtworkSource(context, FakeSongRepository(songs))
        val album = createAlbum().copy(mediaProviders = listOf(MediaProviderType.Shuttle))

        source.handles(album) shouldBe true
        source.open(album) shouldNotBe null
        FakeMediaAudioProvider.requestedIds shouldBe listOf(7L)
    }

    @Test
    fun `an album of remote songs only is not handled`() = runTest {
        val source = MediaStoreAlbumArtworkSource(context, FakeSongRepository(listOf(createSong(MediaProviderType.Jellyfin, externalId = "remote"))))
        val album = createAlbum().copy(mediaProviders = listOf(MediaProviderType.Jellyfin))

        source.handles(album) shouldBe false
        source.open(album) shouldBe null
        FakeMediaAudioProvider.requestedIds shouldBe emptyList()
    }
}
