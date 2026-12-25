package com.simplecityapps.mediaprovider

import com.simplecityapps.shuttle.model.Song

/**
 * The URL a remote song plays from, signed in to its server and capped by the current [StreamingPolicy], and the
 * one it downloads from for offline play: the platform-neutral half of a provider's [MediaInfoProvider], which the iOS
 * player and downloads resolve songs through.
 */
interface StreamUrlProvider {
    /** Whether this provider handles a song whose path has [scheme] (`null` for a path with none). */
    fun handles(scheme: String?): Boolean

    /**
     * [startPositionMs] starts a transcode that far into the song, for a seek in a progressive transcode, which can't be
     * range-seeked; a direct-play stream starts at the beginning either way.
     *
     * [playId] names one play of the song: the same for every stream opened for it (a seek re-opening a transcode), and
     * a different one for another play, even of the same song (repeat one's next). A provider whose stream holds a
     * session on the server (a Plex transcode) keys it by this, until [endPlay]; the server's session need not equal it,
     * as Emby needs a new one for each stream started part-way. Null gives the stream a session of its own, which
     * nothing ends.
     *
     * @throws IllegalStateException when the server can't be signed in to, or the URL can't be built.
     */
    fun streamUrl(
        song: Song,
        startPositionMs: Long = 0,
        playId: String? = null
    ): String

    /**
     * [streamUrl]'s stream, and whether it's a transcode that starts at [startPositionMs]. A provider that can't tell
     * says it isn't, so nothing relies on a start the stream may ignore.
     */
    suspend fun openStream(
        song: Song,
        startPositionMs: Long = 0,
        playId: String? = null
    ): OpenedStream = OpenedStream(streamUrl(song, startPositionMs, playId), transcoded = false)

    /**
     * [playId]'s streams won't be opened again: the track was replaced, skipped, played out or stopped. A provider ends
     * whatever the server holds for it (a transcode session), best effort: a failure is logged, never thrown.
     */
    suspend fun endPlay(playId: String) = Unit

    /**
     * Where to download [song]'s file for offline play: its original, untranscoded file where this platform's player
     * decodes it, otherwise a playable transcode. Null when the server isn't signed in to or the URL can't be built,
     * and always for a local provider, whose songs are already on the device.
     */
    fun downloadSource(song: Song): DownloadSource? = null

    /**
     * Where to try again when [song]'s download was refused with HTTP [httpStatus] (401 or 403): the server's admin
     * turned off downloads after the URL was built, or the session it carries has expired. The stream URL stays
     * available in both cases; the file is recorded as the song's own type. Null when it can't be built.
     */
    fun downloadFallback(
        song: Song,
        httpStatus: Int
    ): DownloadSource? = try {
        DownloadSource(streamUrl(song), song.mimeType)
    } catch (_: IllegalStateException) {
        null
    }
}

/**
 * The server refused the signed-in account with HTTP [status] (401 or 403). Asking again only repeats the refusal, and
 * enough of them get a client banned, so playback stops rather than retrying or skipping on.
 */
class StreamRefusedException(val status: Int) : IllegalStateException("The server refused the request (HTTP $status)") {
    companion object {
        fun isRefusal(status: Int): Boolean = status == 401 || status == 403
    }
}

/** A stream's URL; [transcoded] when it's a transcode started at the position it was asked for. */
data class OpenedStream(
    val url: String,
    val transcoded: Boolean
)

/**
 * A download's URL, and the MIME type of what's actually there: a transcoded download's, not the song's original one,
 * so the file is recorded as what it is.
 */
data class DownloadSource(
    val url: String,
    val mimeType: String
)

/** The provider among these that handles [path] (a `Song.path`), or null for a local song. */
fun Collection<StreamUrlProvider>.forPath(path: String): StreamUrlProvider? = firstOrNull { it.handles(schemeOf(path)) }
