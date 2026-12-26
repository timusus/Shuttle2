package com.simplecityapps.playback.exoplayer

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.analytics.AnalyticsListener
import java.util.TreeMap
import timber.log.Timber

/**
 * Logs why audio dropped out. A rebuffer with little loaded ahead is a slow read; with plenty, slow decoding or
 * processing. An underrun is only reported once audio flows again, so its loaded figure can hide a slow read.
 * Lines name the format and kind of source, never the song.
 *
 * Each song logs its first few of each, then a count when it ends.
 */
class DropoutLogger(
    private val log: (String) -> Unit = { Timber.tag("Dropout").i(it) }
) : AnalyticsListener {
    private var playWhenReady = false

    /** The current song has been ready, and nothing has asked it to load again since. */
    private var ready = false
    private var bufferingSinceMs: Long? = null
    private var bufferingPositionMs = 0L
    private var bufferingLoadedAheadMs = 0L

    private var underruns = 0
    private var rebuffers = 0

    private var uri: Uri? = null
    private var format: Format? = null

    /**
     * By window sequence number: the next song's decoder can start before this one ends, and a reused decoder isn't
     * reported again.
     */
    private val decoders = TreeMap<Long, String>()

    override fun onPlayWhenReadyChanged(eventTime: AnalyticsListener.EventTime, playWhenReady: Boolean, reason: Int) {
        this.playWhenReady = playWhenReady
    }

    override fun onPlaybackStateChanged(eventTime: AnalyticsListener.EventTime, state: Int) {
        val since = bufferingSinceMs
        bufferingSinceMs = null
        when (state) {
            Player.STATE_BUFFERING -> {
                if (ready && playWhenReady) {
                    bufferingSinceMs = eventTime.realtimeMs
                    bufferingPositionMs = eventTime.currentPlaybackPositionMs
                    bufferingLoadedAheadMs = eventTime.totalBufferedDurationMs
                }
            }

            Player.STATE_READY -> {
                ready = true
                if (since != null && ++rebuffers <= LOGGED_PER_SONG) {
                    val where = if (bufferingPositionMs > 0) "mid-song" else "at song start"
                    log(
                        "Rebuffered $where for ${eventTime.realtimeMs - since} ms position=$bufferingPositionMs ms " +
                            "loadedAhead=$bufferingLoadedAheadMs ms; ${song(eventTime)}"
                    )
                }
            }

            else -> ready = false
        }
    }

    override fun onPositionDiscontinuity(
        eventTime: AnalyticsListener.EventTime,
        oldPosition: Player.PositionInfo,
        newPosition: Player.PositionInfo,
        reason: Int
    ) {
        // Reported before the buffering it causes. Other reasons can leave the player ready.
        if (reason == Player.DISCONTINUITY_REASON_SEEK || reason == Player.DISCONTINUITY_REASON_REMOVE) {
            ready = false
            bufferingSinceMs = null
        }
    }

    override fun onMediaItemTransition(eventTime: AnalyticsListener.EventTime, mediaItem: MediaItem?, reason: Int) {
        summarise()
        uri = mediaItem?.localConfiguration?.uri
    }

    override fun onTracksChanged(eventTime: AnalyticsListener.EventTime, tracks: Tracks) {
        format = tracks.groups
            .firstOrNull { it.type == C.TRACK_TYPE_AUDIO && it.isSelected }
            ?.let { group -> (0 until group.length).firstOrNull(group::isTrackSelected)?.let(group::getTrackFormat) }
    }

    override fun onAudioDecoderInitialized(
        eventTime: AnalyticsListener.EventTime,
        decoderName: String,
        initializedTimestampMs: Long,
        initializationDurationMs: Long
    ) {
        decoders[eventTime.mediaPeriodId?.windowSequenceNumber ?: 0] = decoderName
    }

    override fun onAudioUnderrun(
        eventTime: AnalyticsListener.EventTime,
        bufferSize: Int,
        bufferSizeMs: Long,
        elapsedSinceLastFeedMs: Long
    ) {
        if (++underruns > LOGGED_PER_SONG) return
        log(
            "Audio underrun: buffer=$bufferSize B ($bufferSizeMs ms) sinceLastFeed=$elapsedSinceLastFeedMs ms " +
                "position=${eventTime.currentPlaybackPositionMs} ms loadedAhead=${eventTime.totalBufferedDurationMs} ms; ${song(eventTime)}"
        )
    }

    override fun onPlayerReleased(eventTime: AnalyticsListener.EventTime) {
        summarise()
    }

    private fun summarise() {
        if (underruns > LOGGED_PER_SONG || rebuffers > LOGGED_PER_SONG) {
            log("Last song had $underruns audio underruns and $rebuffers rebuffers; only the first $LOGGED_PER_SONG of each were logged")
        }
        underruns = 0
        rebuffers = 0
    }

    private fun song(eventTime: AnalyticsListener.EventTime): String {
        val source = when (uri?.scheme?.lowercase()) {
            null, "file" -> "local file"

            "content" -> "content URI"

            // A downloaded song keeps its server URI
            else -> "server or download"
        }
        val current = eventTime.currentMediaPeriodId?.windowSequenceNumber ?: Long.MAX_VALUE
        val decoder = decoders.floorEntry(current)
        decoder?.let { decoders.headMap(it.key).clear() }
        return "source=$source mime=${format?.sampleMimeType ?: "unknown"} rate=${format?.sampleRate.known()} " +
            "pcm=${pcm(format?.pcmEncoding)} bitrate=${format?.bitrate.known()} decoder=${decoder?.value ?: "none"}"
    }

    private fun Int?.known(): String = if (this == null || this == Format.NO_VALUE) "unknown" else toString()

    private fun pcm(encoding: Int?): String = when (encoding) {
        C.ENCODING_PCM_8BIT -> "8-bit"
        C.ENCODING_PCM_16BIT, C.ENCODING_PCM_16BIT_BIG_ENDIAN -> "16-bit"
        C.ENCODING_PCM_24BIT, C.ENCODING_PCM_24BIT_BIG_ENDIAN -> "24-bit"
        C.ENCODING_PCM_32BIT, C.ENCODING_PCM_32BIT_BIG_ENDIAN -> "32-bit"
        C.ENCODING_PCM_FLOAT -> "float"
        else -> "unknown"
    }

    private companion object {
        const val LOGGED_PER_SONG = 3
    }
}
