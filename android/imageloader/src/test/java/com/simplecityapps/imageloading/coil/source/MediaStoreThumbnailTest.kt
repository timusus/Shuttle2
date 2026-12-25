package com.simplecityapps.imageloading.coil.source

import android.content.res.AssetFileDescriptor
import android.os.ParcelFileDescriptor
import com.simplecityapps.shuttle.model.MediaProviderType
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import java.io.FileNotFoundException
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class MediaStoreThumbnailTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Before
    fun setUp() {
        FakeMediaAudioProvider.register()
    }

    @Test
    fun `returns the thumbnail's bytes on success`() {
        val file = tempFolder.newFile().apply { writeBytes("thumbnail".toByteArray()) }
        FakeMediaAudioProvider.behavior = { AssetFileDescriptor(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY), 0, file.length()) }

        val stream = RuntimeEnvironment.getApplication().contentResolver.openMediaStoreAudioThumbnail(42L)

        stream?.readBytes()?.toString(Charsets.UTF_8) shouldBe "thumbnail"
        FakeMediaAudioProvider.requestedIds shouldBe listOf(42L)
    }

    @Test
    fun `no embedded or folder art throws, carrying MediaProvider's reason`() {
        FakeMediaAudioProvider.behavior = { throw FileNotFoundException("no thumbnail") }

        shouldThrow<FileNotFoundException> { RuntimeEnvironment.getApplication().contentResolver.openMediaStoreAudioThumbnail(42L) }.message shouldBe "no thumbnail"
    }

    @Test
    fun `a permission denial throws`() {
        FakeMediaAudioProvider.behavior = { throw SecurityException("denied") }

        shouldThrow<SecurityException> { RuntimeEnvironment.getApplication().contentResolver.openMediaStoreAudioThumbnail(42L) }
    }

    @Test
    fun `a malformed request throws`() {
        FakeMediaAudioProvider.behavior = { throw IllegalArgumentException("bad size") }

        shouldThrow<IllegalArgumentException> { RuntimeEnvironment.getApplication().contentResolver.openMediaStoreAudioThumbnail(42L) }
    }

    @Test
    fun `directory loaders list folder images for every provider where shared storage listings include them`() {
        canListFolderImages(listOf(MediaProviderType.MediaStore), sharedStorageListsImages = true) shouldBe true
        canListFolderImages(listOf(MediaProviderType.Shuttle), sharedStorageListsImages = true) shouldBe true
    }

    @Test
    fun `directory loaders skip MediaStore-only models where shared storage listings leave images out`() {
        canListFolderImages(listOf(MediaProviderType.MediaStore), sharedStorageListsImages = false) shouldBe false
    }

    @Test
    fun `directory loaders still read SAF folders where shared storage listings leave images out`() {
        // The SAF tree grant covers every file in the tree
        canListFolderImages(listOf(MediaProviderType.Shuttle), sharedStorageListsImages = false) shouldBe true
        canListFolderImages(listOf(MediaProviderType.MediaStore, MediaProviderType.Shuttle), sharedStorageListsImages = false) shouldBe true
    }
}
