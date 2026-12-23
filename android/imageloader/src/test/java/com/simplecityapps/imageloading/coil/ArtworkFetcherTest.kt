package com.simplecityapps.imageloading.coil

import android.content.Context
import android.graphics.Bitmap
import android.util.LruCache
import coil3.ImageLoader
import coil3.Uri
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.disk.DiskCache
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.network.HttpException
import coil3.network.NetworkResponse
import coil3.request.Options
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import javax.imageio.ImageIO
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okio.Buffer
import okio.Path.Companion.toOkioPath
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import timber.log.Timber

@RunWith(RobolectricTestRunner::class)
class ArtworkFetcherTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    private val context: Context = RuntimeEnvironment.getApplication()

    /**
     * Serves every URL as its own bytes, recording the disk cache key each fetch was given; a URL in [images] is served as that
     * image instead, written to the disk cache under its key first, as Coil's network fetcher does.
     */
    private val requestedDiskCacheKeys = mutableListOf<String?>()
    private val images = mutableMapOf<String, ByteArray>()
    private val fakeNetworkFetcherFactory =
        object : Fetcher.Factory<Uri> {
            override fun create(
                data: Uri,
                options: Options,
                imageLoader: ImageLoader
            ): Fetcher = object : Fetcher {
                override suspend fun fetch(): FetchResult {
                    requestedDiskCacheKeys += options.diskCacheKey
                    val image = images[data.toString()] ?: return SourceFetchResult(ImageSource(Buffer().writeUtf8(data.toString()), options.fileSystem), null, DataSource.NETWORK)
                    val diskCache = imageLoader.diskCache!!
                    val editor = diskCache.openEditor(options.diskCacheKey!!)!!
                    diskCache.fileSystem.write(editor.data) { write(image) }
                    val snapshot = editor.commitAndOpenSnapshot()!!
                    return SourceFetchResult(ImageSource(snapshot.data, diskCache.fileSystem, options.diskCacheKey, snapshot), null, DataSource.NETWORK)
                }
            }
        }

    private val imageLoader =
        ImageLoader.Builder(context)
            .components { add(fakeNetworkFetcherFactory) }
            .diskCache {
                DiskCache.Builder()
                    .directory(tempFolder.newFolder("artwork").toOkioPath())
                    .build()
            }
            .build()

    @Test
    fun `falls through sources with nothing or that fail to the first with artwork`() = runTest {
        val result =
            fetch(
                localSource { null },
                localSource { throw IOException("unreadable") },
                localSource { "cover".byteInputStream() },
                localSource { "not reached".byteInputStream() }
            )

        result.readUtf8() shouldBe "cover"
    }

    @Test
    fun `fails when no source has artwork`() = runTest {
        shouldThrow<ArtworkNotFoundException> {
            fetch(localSource { null }, remoteSource { null })
        }
    }

    @Test
    fun `the not-found message holds no part or hash of the key`() = runTest {
        val e = shouldThrow<ArtworkNotFoundException> { fetch(localSource { null }) }

        // A hash of names is reversible from a public list, so the message carries nothing derived from the key
        e.message shouldBe "No artwork found"
    }

    @Test
    fun `a failed load logs one line of what each source did`() = runTest {
        images["https://example.com/thumb.jpg"] = png(250, 250)

        val log = logged {
            shouldThrow<ArtworkNotFoundException> {
                fetch(
                    localSource("Folder", handled = false) { null },
                    localSource("Embedded") { null },
                    localSource("Thumbnail") { throw IOException("no thumbnail\nfor this row") },
                    remoteSource("Server", minimumSize = 500) { "https://example.com/thumb.jpg" }
                )
            }
        }

        log shouldBe listOf("No artwork: Folder=not handled, Embedded=null, Thumbnail=IOException, Server=under 500px")
    }

    @Test
    fun `the miss line holds an exception's class and HTTP status, never its message`() = runTest {
        val log = logged {
            shouldThrow<ArtworkNotFoundException> {
                fetch(
                    localSource("Folder") { throw IOException("No item Song by Artist") },
                    localSource("Server") { throw HttpException(NetworkResponse(code = 404)) }
                )
            }
        }

        log shouldBe listOf("No artwork: Folder=IOException, Server=HttpException 404")
    }

    @Test
    fun `repeated failures of one key are logged once, and another key logs its own`() = runTest {
        val factory = missingFactory(LoggedMisses())

        val log = logged { factory.miss("first", "first", "second") }

        log shouldBe listOf("No artwork: Local=null", "No artwork: Local=null")
    }

    @Test
    fun `a miss is logged again after the artwork cache is cleared`() = runTest {
        val memos = ArtworkMemos()
        val factory = missingFactory(memos.loggedMisses)
        val loader = CoilArtworkImageLoader(context, imageLoader, LruCache(1), memos, UnconfinedTestDispatcher(testScheduler), UnconfinedTestDispatcher(testScheduler))

        val log = logged {
            factory.miss("first")
            loader.clearCache()
            factory.miss("first")
        }

        log shouldBe listOf("No artwork: Local=null", "No artwork: Local=null")
    }

    @Test
    fun `no more misses are logged once the cap is reached`() = runTest {
        val factory = missingFactory(LoggedMisses())

        val log = logged { factory.miss(*Array(LoggedMisses.CAPACITY + 5) { "$it" }) }

        log.size shouldBe 300
    }

    private fun missingFactory(loggedMisses: LoggedMisses) = ArtworkFetcher.Factory<String>(cacheKey = { "key:$it" }, sources = listOf(localSource { null }), loggedMisses = loggedMisses)

    private suspend fun ArtworkFetcher.Factory<String>.miss(vararg models: String) = models.forEach { model ->
        shouldThrow<ArtworkNotFoundException> { create(model, Options(context), imageLoader).fetch() }
    }

    @Test
    fun `a successful load logs nothing`() = runTest {
        logged {
            fetch(localSource { throw IOException("unreadable") }, localSource { "cover".byteInputStream() })
        } shouldBe emptyList()
    }

    private suspend fun logged(block: suspend () -> Unit): List<String> {
        val messages = mutableListOf<String>()
        val tree = object : Timber.Tree() {
            override fun log(priority: Int, tag: String?, message: String, t: Throwable?) {
                messages += message
            }
        }
        Timber.plant(tree)
        try {
            block()
        } finally {
            Timber.uproot(tree)
        }
        return messages
    }

    @Test
    fun `local artwork is cached under the model's key, so the next load skips the sources`() = runTest {
        fetch(localSource { "cover".byteInputStream() }).readUtf8()

        val cached = fetch(localSource { throw AssertionError("the cache should answer first") })

        cached.readUtf8() shouldBe "cover"
        (cached as SourceFetchResult).dataSource shouldBe DataSource.DISK
    }

    @Test
    fun `remote artwork is fetched through the network fetcher under the model's key`() = runTest {
        val result = fetch(localSource { null }, remoteSource { "https://example.com/cover.jpg" })

        result.readUtf8() shouldBe "https://example.com/cover.jpg"
        requestedDiskCacheKeys shouldBe listOf(MODEL_KEY)
    }

    @Test
    fun `a local image under the source's minimum size counts as absent`() = runTest {
        val result = fetch(localSource(minimumSize = 500) { png(250, 250).inputStream() }, localSource { png(600, 600).inputStream() })

        result.imageSize() shouldBe (600 to 600)
    }

    @Test
    fun `an image is measured on its shorter side`() = runTest {
        val result = fetch(localSource(minimumSize = 500) { png(1000, 400).inputStream() }, localSource { png(600, 600).inputStream() })

        result.imageSize() shouldBe (600 to 600)
    }

    @Test
    fun `an image at the minimum size is taken`() = runTest {
        fetch(localSource(minimumSize = 500) { png(500, 800).inputStream() }).imageSize() shouldBe (500 to 800)
    }

    @Test
    fun `a remote image under the minimum size falls through, and isn't left in the cache`() = runTest {
        images["https://example.com/thumb.jpg"] = png(250, 250)

        fetch(remoteSource(minimumSize = 500) { "https://example.com/thumb.jpg" }, localSource { png(600, 600).inputStream() }).imageSize() shouldBe (600 to 600)

        val cached = fetch(localSource { throw AssertionError("the cache should answer first") })
        cached.imageSize() shouldBe (600 to 600)
    }

    @Test
    fun `with nothing else, an image under the minimum size leaves no artwork`() = runTest {
        images["https://example.com/thumb.jpg"] = png(250, 250)

        shouldThrow<ArtworkNotFoundException> {
            fetch(remoteSource(minimumSize = 500) { "https://example.com/thumb.jpg" })
        }
        imageLoader.diskCache!!.openSnapshot(MODEL_KEY) shouldBe null
    }

    private suspend fun fetch(vararg sources: ArtworkSource<String>): FetchResult = ArtworkFetcher.Factory<String>(cacheKey = { MODEL_KEY }, sources = sources.toList(), loggedMisses = LoggedMisses())
        .create("model", Options(context), imageLoader)
        .fetch()!!

    private fun FetchResult.readUtf8(): String = (this as SourceFetchResult).source.use { it.source().readUtf8() }

    private fun FetchResult.imageSize(): Pair<Int, Int> = (this as SourceFetchResult).source.use { source ->
        val image = ImageIO.read(source.source().inputStream())
        image.width to image.height
    }

    private fun png(
        width: Int,
        height: Int
    ): ByteArray = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(width, height, BufferedImage.TYPE_INT_RGB), "png", it) }.toByteArray()

    private fun localSource(
        name: String = "Local",
        minimumSize: Int = 0,
        handled: Boolean = true,
        open: () -> InputStream?
    ) = object : ArtworkSource.Local<String> {
        override val name = name

        override val minimumSize = minimumSize

        override fun handles(model: String): Boolean = handled

        override suspend fun open(model: String): InputStream? = open()
    }

    private fun remoteSource(
        name: String = "Remote",
        minimumSize: Int = 0,
        url: () -> String?
    ) = object : ArtworkSource.Remote<String> {
        override val name = name

        override val minimumSize = minimumSize

        override suspend fun url(model: String): String? = url()
    }

    private companion object {
        const val MODEL_KEY = "song:Artist_Album_Song"
    }
}
