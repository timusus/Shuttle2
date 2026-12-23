package com.simplecityapps.imageloading.coil

import android.graphics.BitmapFactory
import coil3.ImageLoader
import coil3.decode.DataSource
import coil3.decode.ImageSource
import coil3.disk.DiskCache
import coil3.fetch.FetchResult
import coil3.fetch.Fetcher
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import coil3.toUri
import com.simplecityapps.shuttle.telemetry.TelemetryScrubber
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okio.Buffer
import okio.BufferedSource
import okio.source
import timber.log.Timber

/**
 * Loads a model's artwork from the first of its [sources] that has any, falling through the rest when one has nothing, fails,
 * or has only an image smaller than its [ArtworkSource.minimumSize].
 *
 * Coil picks a single fetcher per model, so this is where the source chain lives. Whatever a source returns is stored in the
 * disk cache under the model's key: local artwork is written there once read, and remote artwork is cached by the network
 * fetcher under the same key, so a later load skips the chain entirely.
 */
internal class ArtworkFetcher<T : Any>(
    private val model: T,
    private val diskCacheKey: String,
    private val sources: List<ArtworkSource<T>>,
    private val options: Options,
    private val imageLoader: ImageLoader,
    private val loggedMisses: MutableSet<String>
) : Fetcher {
    override suspend fun fetch(): FetchResult {
        readDiskCache()?.let { return it }
        val outcomes = mutableListOf<String>()
        for (source in sources) {
            val outcome =
                try {
                    when {
                        !source.handles(model) -> Outcome.Missed("not handled")
                        source is ArtworkSource.Local -> fetchLocal(source)
                        else -> fetchRemote(source as ArtworkSource.Remote)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Outcome.Missed("${e.javaClass.simpleName}: ${TelemetryScrubber.scrub(e.message.orEmpty())}".replace('\n', ' '))
                }
            when (outcome) {
                is Outcome.Found -> return outcome.result
                is Outcome.Missed -> outcomes += "${source.name}=${outcome.reason}"
            }
        }
        // Info, so it reaches the debug log users can share; once, as every rebind asks again
        if (loggedMisses.add(diskCacheKey)) Timber.i("No artwork: ${outcomes.joinToString()}")
        throw ArtworkNotFoundException()
    }

    private sealed interface Outcome {
        class Found(val result: FetchResult) : Outcome

        class Missed(val reason: String) : Outcome
    }

    private suspend fun fetchLocal(source: ArtworkSource.Local<T>): Outcome {
        val buffer = Buffer()
        val stream = source.open(model) ?: return Outcome.Missed("null")
        stream.source().use { input ->
            // Read in chunks, so a cancelled load stops reading and closes the stream
            while (input.read(buffer, READ_CHUNK_BYTES) != -1L) {
                currentCoroutineContext().ensureActive()
            }
        }
        if (buffer.size == 0L) return Outcome.Missed("null")
        if (!buffer.isAtLeast(source.minimumSize)) return Outcome.Missed("under ${source.minimumSize}px")
        return Outcome.Found(
            SourceFetchResult(
                source = writeDiskCache(buffer) ?: ImageSource(buffer, options.fileSystem),
                mimeType = null,
                dataSource = DataSource.DISK
            )
        )
    }

    private suspend fun fetchRemote(source: ArtworkSource.Remote<T>): Outcome {
        val url = source.url(model) ?: return Outcome.Missed("null")
        val (fetcher, _) = imageLoader.components.newFetcher(url.toUri(), options.copy(diskCacheKey = diskCacheKey), imageLoader) ?: return Outcome.Missed("null")
        val result = fetcher.fetch() ?: return Outcome.Missed("null")
        if (source.minimumSize > 0 && result is SourceFetchResult && !result.source.source().peek().isAtLeast(source.minimumSize)) {
            // The network fetcher has cached it under the model's key already; drop it, or the next load would read it back
            result.source.close()
            imageLoader.diskCache?.remove(diskCacheKey)
            return Outcome.Missed("under ${source.minimumSize}px")
        }
        return Outcome.Found(result)
    }

    /** Whether this image is at least [minimumSize] pixels on its shorter side; one whose size can't be read passes, for the decoder to judge. */
    private fun BufferedSource.isAtLeast(minimumSize: Int): Boolean {
        if (minimumSize <= 0) return true
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        peek().inputStream().use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return true
        return minOf(bounds.outWidth, bounds.outHeight) >= minimumSize
    }

    private fun readDiskCache(): FetchResult? {
        if (!options.diskCachePolicy.readEnabled) return null
        val diskCache = imageLoader.diskCache ?: return null
        val snapshot = diskCache.openSnapshot(diskCacheKey) ?: return null
        return SourceFetchResult(snapshot.toImageSource(diskCache), mimeType = null, dataSource = DataSource.DISK)
    }

    private fun writeDiskCache(buffer: Buffer): ImageSource? {
        if (!options.diskCachePolicy.writeEnabled) return null
        val diskCache = imageLoader.diskCache ?: return null
        val editor = diskCache.openEditor(diskCacheKey) ?: return null
        return try {
            diskCache.fileSystem.write(editor.data) { writeAll(buffer.peek()) }
            editor.commitAndOpenSnapshot()?.toImageSource(diskCache)
        } catch (e: IOException) {
            Timber.v("Failed to cache artwork (${e.message})")
            runCatching { editor.abort() }
            null
        }
    }

    private fun DiskCache.Snapshot.toImageSource(diskCache: DiskCache): ImageSource = ImageSource(file = data, fileSystem = diskCache.fileSystem, diskCacheKey = diskCacheKey, closeable = this)

    class Factory<T : Any>(
        private val cacheKey: (T) -> String,
        private val sources: List<ArtworkSource<T>>
    ) : Fetcher.Factory<T> {
        // The image loader is a singleton, so this lasts as long as the process
        private val loggedMisses: MutableSet<String> = ConcurrentHashMap.newKeySet()

        override fun create(
            data: T,
            options: Options,
            imageLoader: ImageLoader
        ): Fetcher = ArtworkFetcher(
            model = data,
            diskCacheKey = options.diskCacheKey ?: cacheKey(data),
            sources = sources,
            options = options,
            imageLoader = imageLoader,
            loggedMisses = loggedMisses
        )
    }

    private companion object {
        const val READ_CHUNK_BYTES = 64L * 1024
    }
}

// Keys are built from artist and album names, and a hash of short public text is reversible, so no key goes in
class ArtworkNotFoundException : IOException("No artwork found")
