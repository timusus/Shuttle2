package com.simplecityapps.mediaprovider.server.mediabrowser

import com.simplecityapps.mediaprovider.DownloadSource
import com.simplecityapps.mediaprovider.OpenedStream
import com.simplecityapps.mediaprovider.StreamUrlProvider
import com.simplecityapps.mediaprovider.StreamingPolicy
import com.simplecityapps.mediaprovider.server.AuthenticatedCredentials
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.settings.TranscodeFormat
import com.simplecityapps.shuttle.streaming.DeliveredFormat
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi
import kotlin.concurrent.atomics.update
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A song's authenticated stream URL, direct play where the player decodes the file, else a capped transcode in the
 * chosen codec, and its download URL: the original, or a transcode at the download cap when the song is over it.
 */
@OptIn(ExperimentalAtomicApi::class)
open class MediaBrowserStreamUrlProvider(
    private val authenticationManager: MediaBrowserAuthenticationManager,
    private val streamingPolicy: StreamingPolicy
) : StreamUrlProvider {
    private val scheme = authenticationManager.server.songPathPrefix.substringBefore("://")
    private val transcodeAnswers = AtomicReference(emptyMap<TranscodeQuestion, Boolean>())

    override fun handles(scheme: String?): Boolean = scheme == this.scheme

    override fun streamUrl(
        song: Song,
        startPositionMs: Long,
        playId: String?
    ): String {
        val maxBitrateKbps = streamingPolicy.maxBitrateKbps()
        val format = streamingPolicy.transcodeFormat()
        val url = universalPath(song, credentials(), maxBitrateKbps, startPositionMs, format, playId)
        streamingPolicy.streamOpened(song.path, delivered(song, maxBitrateKbps, format))
        return url
    }

    /**
     * The universal stream is a transcode, which starts at `StartTimeTicks`, wherever the server's `PlaybackInfo` says
     * it doesn't send the original; [delivered]'s guess stands in when the server can't say in [PLAYBACK_INFO_TIMEOUT_MS].
     * The server's answer is kept per song, cap and format, so a seek's reopen neither asks again nor flips the answer
     * mid-song, and a change of quality asks afresh.
     */
    override suspend fun openStream(
        song: Song,
        startPositionMs: Long,
        playId: String?
    ): OpenedStream {
        val authenticatedCredentials = credentials()
        val maxBitrateKbps = streamingPolicy.maxBitrateKbps()
        val format = streamingPolicy.transcodeFormat()
        val url = universalPath(song, authenticatedCredentials, maxBitrateKbps, startPositionMs, format, playId)
        val itemId = song.itemId()
        val question = TranscodeQuestion(itemId, maxBitrateKbps, format, song.isOverCap(maxBitrateKbps))
        val transcodes = transcodeAnswers.load()[question]
            ?: withTimeoutOrNull(PLAYBACK_INFO_TIMEOUT_MS) {
                authenticationManager.transcodes(itemId, authenticatedCredentials, maxBitrateKbps, format, question.overCap)
            }?.also { answer ->
                transcodeAnswers.update { answers -> (if (answers.size >= MAX_REMEMBERED_ANSWERS) emptyMap() else answers) + (question to answer) }
            }
        val delivered = when (transcodes) {
            true -> authenticationManager.streamTarget(format).codec.delivered(maxBitrateKbps)
            false -> null
            null -> delivered(song, maxBitrateKbps, format)
        }
        streamingPolicy.streamOpened(song.path, delivered)
        return OpenedStream(url, transcoded = delivered != null)
    }

    private fun credentials(): AuthenticatedCredentials = authenticationManager.getAuthenticatedCredentials()
        ?: throw IllegalStateException("Failed to authenticate")

    private fun universalPath(
        song: Song,
        authenticatedCredentials: AuthenticatedCredentials,
        maxBitrateKbps: Int?,
        startPositionMs: Long,
        format: TranscodeFormat,
        playId: String?
    ): String = authenticationManager.buildUniversalPath(
        itemId = song.itemId(),
        authenticatedCredentials = authenticatedCredentials,
        maxBitrateKbps = maxBitrateKbps,
        startPositionMs = startPositionMs,
        format = format,
        playId = playId,
        overCap = song.isOverCap(maxBitrateKbps)
    ) ?: throw IllegalStateException("Failed to build $scheme path")

    /**
     * The original file ([MediaBrowserAuthenticationManager.buildDownloadPath]), recorded as the song's own type, unless the
     * download quality caps it below the song's bitrate (or the bitrate is unknown), or the player can't decode its
     * codec (ALAC): then a progressive transcode (at the cap, if any) in the chosen codec.
     */
    override fun downloadSource(song: Song): DownloadSource? {
        val authenticatedCredentials = authenticationManager.getAuthenticatedCredentials() ?: return null
        val maxBitrateKbps = streamingPolicy.downloadMaxBitrateKbps()
        val bitRate = song.bitRate
        val overCap = maxBitrateKbps != null && (bitRate == null || bitRate > maxBitrateKbps)
        if (overCap || !authenticationManager.directPlays(song.audioCodec)) {
            return transcodedDownload(song, authenticatedCredentials)
        }
        val url = authenticationManager.buildDownloadPath(song.itemId(), authenticatedCredentials) ?: return null
        return DownloadSource(url, song.mimeType)
    }

    /**
     * A song the player can't decode (ALAC) falls back to the same transcode [downloadSource] gives it: the static
     * stream is the original, which would be saved undecodable. Any other song falls back to the static stream, recorded
     * as its own type. A 403 means the server has revoked download permission, so it's remembered (a transcode isn't
     * the Download endpoint, so one refused says nothing of it); a 401 may only be an expired session.
     */
    override fun downloadFallback(
        song: Song,
        httpStatus: Int
    ): DownloadSource? {
        val authenticatedCredentials = authenticationManager.getAuthenticatedCredentials() ?: return null
        if (!authenticationManager.directPlays(song.audioCodec)) return transcodedDownload(song, authenticatedCredentials)
        if (httpStatus == 403) authenticationManager.disableDownloadPermission()
        val url = authenticationManager.buildStreamPath(song.itemId(), authenticatedCredentials) ?: return null
        return DownloadSource(url, song.mimeType)
    }

    /** A progressive transcode in the chosen codec, at the download cap if there is one. */
    private fun transcodedDownload(
        song: Song,
        authenticatedCredentials: AuthenticatedCredentials
    ): DownloadSource? = authenticationManager.buildTranscodedDownloadPath(
        itemId = song.itemId(),
        authenticatedCredentials = authenticatedCredentials,
        maxBitrateKbps = streamingPolicy.downloadMaxBitrateKbps(),
        format = streamingPolicy.transcodeFormat()
    )

    /**
     * What the server sends: the universal endpoint decides, so this is the decision it makes for a song whose bitrate is
     * known to be over the cap, or whose codec the player can't decode as it is: a transcode (at the cap, if any) in the
     * chosen codec. A decodable song within the cap, or of unknown bitrate, is taken to play as the original file.
     */
    private fun delivered(
        song: Song,
        maxBitrateKbps: Int?,
        format: TranscodeFormat
    ): DeliveredFormat? {
        if (!song.isOverCap(maxBitrateKbps) && authenticationManager.directPlays(song.audioCodec)) return null
        return authenticationManager.streamTarget(format).codec.delivered(maxBitrateKbps)
    }

    private fun Song.isOverCap(maxBitrateKbps: Int?): Boolean {
        val bitRate = bitRate
        return maxBitrateKbps != null && bitRate != null && bitRate > maxBitrateKbps
    }

    private fun Song.itemId(): String = path.substringAfterLast('/')

    private data class TranscodeQuestion(
        val itemId: String,
        val maxBitrateKbps: Int?,
        val format: TranscodeFormat,
        val overCap: Boolean
    )

    private companion object {
        const val PLAYBACK_INFO_TIMEOUT_MS = 3_000L
        const val MAX_REMEMBERED_ANSWERS = 256
    }
}
