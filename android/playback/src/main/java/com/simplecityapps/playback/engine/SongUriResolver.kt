package com.simplecityapps.playback.engine

import android.content.ContentResolver
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import com.simplecityapps.mediaprovider.StreamRefusedException
import com.simplecityapps.mediaprovider.TimeSeekableStream
import com.simplecityapps.playback.awaitBlocking
import com.simplecityapps.playback.exoplayer.MediaResolver
import com.simplecityapps.playback.queue.QueueEntries
import com.simplecityapps.playback.queue.QueueEntry
import com.simplecityapps.playback.queue.uri
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async

/**
 * Resolves a remote song's own URI (`jellyfin://`, `emby://`, `plex://`, `subsonic://`) to the URL it streams from, only when the
 * player opens it, so building a queue never waits on a server.
 *
 * A URI's entry is found in [QueueEntries] by the uid in its fragment; [queued] starts its resolution afresh and
 * [retainOnly] forgets the resolutions of entries the playlist no longer holds.
 * [dataSourceFactory]'s data sources ask [mediaResolver] for that entry's stream, under its play id, when they open its URI. They open
 * it on one of the player's loader threads, which Media3 lets a data source's open block, so that thread
 * waits (see [awaitBlocking]) while the resolution runs on [ioContext]; cancelling the load interrupts the wait. File,
 * content and http(s) URIs open as they are.
 */
class SongUriResolver(
    private val mediaResolver: MediaResolver,
    ioContext: CoroutineContext,
    private val deviceAudio: DeviceAudio = DeviceAudio.None
) {
    private val scope = CoroutineScope(SupervisorJob() + ioContext)

    /**
     * Each URI's stream, resolving or resolved, so a seek or retry, or the stream-type probe and then the player
     * opening the same URI, asks the server once.
     */
    private val resolutions = ConcurrentHashMap<String, Deferred<Resolution>>()

    /** Starts [entries] afresh, before they join the playlist. */
    fun queued(entries: List<QueueEntry>) {
        entries.forEach { entry ->
            val uri = entry.uri()
            // A newly queued item resolves afresh, as a stream URL can carry a token that expires. A load already
            // waiting on the earlier resolution (the same entry, queued again) still gets it.
            if (!uri.isDirect()) resolutions.remove(uri.toString())
        }
    }

    /** Forgets every resolution but those of the songs [playlist] holds, so what's recorded stays bounded by the playlist. */
    fun retainOnly(playlist: List<QueueEntry>) {
        // A queue of local files records nothing, and this runs on every change to the queue.
        if (resolutions.isEmpty()) return
        val keep = playlist.mapTo(HashSet()) { entry -> entry.uri().toString() }
        (resolutions.keys - keep).forEach { key -> resolutions.remove(key)?.cancel() }
    }

    fun dataSourceFactory(upstream: DataSource.Factory): DataSource.Factory = DataSource.Factory { SongDataSource(upstream.createDataSource()) }

    /**
     * Whether [uri] (a song's own URI) resolved to a stream that seeks by time. False until it has resolved, which it has
     * by the time the player picks the stream's extractor: that follows opening it.
     */
    fun isTimeSeekable(uri: Uri): Boolean = resolutions[uri.toString()]?.resolved()?.timeSeek != null

    /**
     * Whether [uri] (a song's own URI) resolved to a transcode the server drops when another starts (see
     * [com.simplecityapps.playback.exoplayer.ResolvedMedia.isReplaceableTranscode]). Its cached resolution stays valid after that: the URL starts the transcode
     * afresh each time it's requested, so the player opening it again restarts it.
     */
    fun isReplaceableTranscode(uri: Uri): Boolean = resolutions[uri.toString()]?.resolved()?.isReplaceableTranscode == true

    /**
     * Whether [url] (one the player fetched: a stream, or an HLS playlist or segment) is a transcode URL (a `transcode`
     * path segment) on the server of a transcode that it drops when another starts, so a 404 from it means that transcode
     * was replaced: retrying won't bring it back. Other URLs on that server (direct-play files) are retried as usual.
     */
    fun servesReplaceableTranscode(url: Uri): Boolean = "transcode" in url.pathSegments && resolutions.values.any { deferred ->
        val resolution = deferred.resolved() ?: return@any false
        resolution.isReplaceableTranscode && resolution.uri.isOnServerOf(url)
    }

    /**
     * The server didn't accept the sign-in [url] carries, so every stream resolved from it is resolved again when next
     * opened. Kept until then, as the queries above still describe what's playing.
     */
    private fun unauthorized(url: Uri) {
        resolutions.values.forEach { deferred ->
            deferred.resolved()?.takeIf { it.uri.isOnServerOf(url) }?.unauthorized = true
        }
    }

    private fun Uri.isOnServerOf(other: Uri): Boolean = scheme == other.scheme && encodedAuthority == other.encodedAuthority

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun Deferred<Resolution>.resolved(): Resolution? = takeIf { it.isCompleted && it.getCompletionExceptionOrNull() == null }?.getCompleted()

    private fun resolve(dataSpec: DataSpec): Resolution {
        val key = dataSpec.uri.toString()
        resolutions[key]?.let { if (it.resolved()?.unauthorized == true) resolutions.remove(key, it) }
        val resolution = resolutions[key] ?: startResolving(key, dataSpec.uri)
        return try {
            resolution.awaitBlocking()
        } catch (e: InterruptedIOException) {
            throw e
        } catch (e: Exception) {
            // Forget the failure, so the next load asks again.
            resolutions.remove(key, resolution)
            throw e as? MediaResolutionException ?: MediaResolutionException("Resolving a ${dataSpec.uri.scheme} URI was cancelled", e)
        }
    }

    private fun startResolving(
        key: String,
        uri: Uri
    ): Deferred<Resolution> {
        // A remote entry's URI carries its uid as the fragment (see [QueueEntry.uri]).
        val entry = uri.fragment?.toLongOrNull()?.let { uid -> QueueEntries[uid] } ?: throw MediaResolutionException("No song queued for ${uri.scheme} URI")
        val song = entry.song
        val resolution =
            scope.async(start = CoroutineStart.LAZY) {
                try {
                    // A seek that reopens a transcode reuses this resolution, so it keeps the play's id.
                    val media = mediaResolver.resolve(song, entry.playId)
                    Resolution(Uri.parse(media.uri), media.timeSeek, media.isReplaceableTranscode)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    throw MediaResolutionException("Failed to resolve song ${song.id}", e)
                }
            }
        // Another loader may have started resolving this URI meanwhile; share its resolution.
        resolutions.putIfAbsent(key, resolution)?.let { existing ->
            resolution.cancel()
            return existing
        }
        resolution.start()
        return resolution
    }

    private class Resolution(
        val uri: Uri,
        val timeSeek: TimeSeekableStream?,
        val isReplaceableTranscode: Boolean
    ) {
        @Volatile
        var unauthorized = false
    }

    /**
     * Opens a remote song's URI as its stream, and direct URIs as they are. A stream that seeks by time
     * ([TimeSeekableStream]) is opened from the second the requested byte position stands for, then read on to the
     * position itself, and reported as long as its bitrate makes it, so the extractor (a constant-bitrate seeker) knows
     * its duration and maps a seek to a byte position this turns back into a time.
     */
    private inner class SongDataSource(private val upstream: DataSource) : DataSource {
        private var uri: Uri? = null

        override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

        override fun open(dataSpec: DataSpec): Long = try {
            openSource(dataSpec)
        } catch (e: HttpDataSource.InvalidResponseCodeException) {
            // Here rather than on the song's URI alone: an HLS playlist or segment is refused on its own http URL.
            if (e.responseCode == HTTP_UNAUTHORIZED) unauthorized(e.dataSpec.uri)
            throw e
        }

        private fun openSource(dataSpec: DataSpec): Long {
            val path = dataSpec.uri.path
            if (path != null && dataSpec.uri.scheme == ContentResolver.SCHEME_FILE) return openDeviceSong(dataSpec, path)
            if (dataSpec.uri.isDirect()) return openAsIs(dataSpec)
            val resolution = resolve(dataSpec)
            val timeSeek = resolution.timeSeek ?: return upstream.open(dataSpec.withUri(resolution.uri)).also { uri = resolution.uri }
            val position = dataSpec.position
            val offsetSeconds = position / timeSeek.bytesPerSecond
            val streamUri = if (offsetSeconds > 0) Uri.parse(timeSeek.urlAt(offsetSeconds)) else resolution.uri
            uri = streamUri
            upstream.open(dataSpec.buildUpon().setUri(streamUri).setPosition(0).setLength(C.LENGTH_UNSET.toLong()).build())
            skip(position - offsetSeconds * timeSeek.bytesPerSecond)
            return when {
                dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length

                // With no duration there's no estimate, so the length is unknown rather than nothing
                timeSeek.estimatedLength <= 0 -> C.LENGTH_UNSET.toLong()

                else -> (timeSeek.estimatedLength - position).coerceAtLeast(0)
            }
        }

        private fun openAsIs(dataSpec: DataSpec): Long = upstream.open(dataSpec).also { uri = dataSpec.uri }

        /**
         * Opens a device song by its MediaStore row, else by its file. It reports the file's URI either way, whose
         * extension the player picks an extractor by.
         */
        private fun openDeviceSong(
            dataSpec: DataSpec,
            path: String
        ): Long {
            deviceAudio.contentUri(path)?.let { row ->
                try {
                    return upstream.open(dataSpec.withUri(row)).also { uri = dataSpec.uri }
                } catch (e: InterruptedIOException) {
                    throw e
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    // A source that failed to open must be closed before it opens something else.
                    upstream.close()
                } catch (e: RuntimeException) {
                    upstream.close()
                }
            }
            return try {
                openAsIs(dataSpec)
            } catch (e: IOException) {
                throw if (deviceAudio.lacksAccess(path)) MusicAccessException() else e
            }
        }

        private fun skip(bytes: Long) {
            val buffer = ByteArray(SKIP_BUFFER_SIZE)
            var remaining = bytes
            while (remaining > 0) {
                val read = upstream.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
                if (read == C.RESULT_END_OF_INPUT) return
                remaining -= read
            }
        }

        override fun read(
            buffer: ByteArray,
            offset: Int,
            length: Int
        ): Int = upstream.read(buffer, offset, length)

        override fun getUri(): Uri? = uri

        override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

        override fun close() {
            uri = null
            upstream.close()
        }
    }

    companion object {
        private const val SKIP_BUFFER_SIZE = 8 * 1024

        private val DIRECT_SCHEMES = setOf(null, "file", "content", "android.resource", "asset", "rawresource", "data", "http", "https")

        /** Whether the player can open this URI as it is, without asking a media provider for its stream. */
        fun Uri.isDirect(): Boolean = scheme?.lowercase() in DIRECT_SCHEMES
    }
}

/** A song's stream couldn't be resolved (e.g. its server can't be reached). Retrying the load won't help. */
class MediaResolutionException(
    message: String,
    cause: Throwable? = null
) : IOException(message, cause)

/**
 * [DefaultLoadErrorHandlingPolicy], except these loads fail at once, with no retry: one that failed to resolve its stream,
 * and a 404 from the server of a transcode it drops when another starts ([isReplaceableTranscodeServer]: see
 * [SongUriResolver.servesReplaceableTranscode]), which [com.simplecityapps.playback.ItemLoader] re-opens instead.
 */
class S2LoadErrorHandlingPolicy(private val isReplaceableTranscodeServer: (Uri) -> Boolean = { false }) : DefaultLoadErrorHandlingPolicy() {
    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val exception = loadErrorInfo.exception
        val replacedTranscode = exception.notFound()?.let { notFound -> isReplaceableTranscodeServer(notFound.dataSpec.uri) } == true
        val pointless = exception.isResolutionFailure() || replacedTranscode || exception.isAuthRefusal() || exception.isMusicAccessFailure()
        return if (pointless) C.TIME_UNSET else super.getRetryDelayMsFor(loadErrorInfo)
    }
}

/** Whether the server refused this, or what caused it: asking again only gets refused again. */
fun Throwable.isAuthRefusal(): Boolean = generateSequence(this) { it.cause }.any {
    it is StreamRefusedException || (it is HttpDataSource.InvalidResponseCodeException && StreamRefusedException.isRefusal(it.responseCode))
}

/** Whether the server didn't accept the sign-in (401, not a 403), so the session may be dead. */
fun Throwable.isUnauthorized(): Boolean = generateSequence(this) { it.cause }.any {
    (it is StreamRefusedException && it.status == HTTP_UNAUTHORIZED) || (it is HttpDataSource.InvalidResponseCodeException && it.responseCode == HTTP_UNAUTHORIZED)
}

/** Whether this, or anything that caused it, is a [MediaResolutionException]. */
fun Throwable.isResolutionFailure(): Boolean = generateSequence(this) { it.cause }.any { it is MediaResolutionException }

/** The 404 that this is, or that caused it, if any. */
fun Throwable.notFound(): HttpDataSource.InvalidResponseCodeException? = generateSequence(this) { it.cause }
    .filterIsInstance<HttpDataSource.InvalidResponseCodeException>()
    .firstOrNull { it.responseCode == HTTP_NOT_FOUND }

private const val HTTP_UNAUTHORIZED = 401
private const val HTTP_NOT_FOUND = 404
