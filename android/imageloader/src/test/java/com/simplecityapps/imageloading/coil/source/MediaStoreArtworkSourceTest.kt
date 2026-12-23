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

/** [MediaStoreAlbumArtworkSource]'s choice of which song's thumbnail to fetch. */
@RunWith(RobolectricTestRunner::class)
class MediaStoreArtworkSourceTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val context = RuntimeEnvironment.getApplication()

    @Before
    fun setUp() {
        FakeMediaAudioProvider.register()
        val file = tempFolder.newFile().apply { writeBytes("art".toByteArray()) }
        FakeMediaAudioProvider.behavior = { AssetFileDescriptor(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY), 0, file.length()) }
    }

    @Test
    fun `album art comes from the first song with a MediaStore id, skipping songs from other providers`() = runTest {
        val songs =
            listOf(
                createSong(MediaProviderType.Jellyfin, externalId = "remote"),
                createSong(MediaProviderType.MediaStore, externalId = "7"),
                createSong(MediaProviderType.MediaStore, externalId = "8")
            )
        val source = MediaStoreAlbumArtworkSource(context, FakeSongRepository(songs))

        source.open(createAlbum()) shouldNotBe null
        FakeMediaAudioProvider.requestedIds shouldBe listOf(7L)
    }

    @Test
    fun `nothing is fetched when no song has a MediaStore id`() = runTest {
        val songs = listOf(createSong(MediaProviderType.Jellyfin, externalId = "remote"))

        MediaStoreAlbumArtworkSource(context, FakeSongRepository(songs)).open(createAlbum()) shouldBe null
        FakeMediaAudioProvider.requestedIds shouldBe emptyList()
    }
}
