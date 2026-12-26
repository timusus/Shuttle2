package com.simplecityapps.playback.exoplayer

import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackGroup
import androidx.media3.common.Tracks
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.source.MediaSource.MediaPeriodId
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// Robolectric: MediaItem parses its URI with android.net.Uri.
@RunWith(RobolectricTestRunner::class)
class DropoutLoggerTest {
    private val lines = mutableListOf<String>()
    private val logger = DropoutLogger { lines += it }

    @Test
    fun `buffering mid song is logged with its length, what was loaded when it began and the song's format`() {
        startPlaying("/storage/1234-ABCD/Music/Secret Song.flac")

        state(Player.STATE_BUFFERING, at = 10_000, position = 61_000, buffered = 40_000)
        state(Player.STATE_READY, at = 10_480, position = 61_000, buffered = 45_000)

        lines.shouldContainExactly(
            "Rebuffered mid-song for 480 ms position=61000 ms loadedAhead=40000 ms; " +
                "source=local file mime=audio/flac rate=96000 pcm=24-bit bitrate=unknown decoder=c2.android.flac.decoder"
        )
    }

    @Test
    fun `an underrun reports the buffer, the last feed and what's loaded ahead`() {
        startPlaying("content://media/external/audio/media/7")

        logger.onAudioUnderrun(eventTime(position = 5_000, buffered = 48_000), 65_536, 371, 912)

        lines.shouldContainExactly(
            "Audio underrun: buffer=65536 B (371 ms) sinceLastFeed=912 ms position=5000 ms loadedAhead=48000 ms; " +
                "source=content URI mime=audio/flac rate=96000 pcm=24-bit bitrate=unknown decoder=c2.android.flac.decoder"
        )
    }

    @Test
    fun `the first load of a song is not logged`() {
        logger.onPlayWhenReadyChanged(eventTime(), true, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        transition("/music/a.flac")
        state(Player.STATE_BUFFERING)
        state(Player.STATE_READY, at = 500)

        lines.shouldBeEmpty()
    }

    @Test
    fun `buffering for a seek is not logged`() {
        startPlaying("/music/a.flac")

        discontinuity(Player.DISCONTINUITY_REASON_SEEK)
        state(Player.STATE_BUFFERING, position = 90_000)
        state(Player.STATE_READY, at = 500, position = 90_000)

        lines.shouldBeEmpty()
    }

    @Test
    fun `buffering after a skip is not logged`() {
        startPlaying("/music/a.flac")

        discontinuity(Player.DISCONTINUITY_REASON_SEEK)
        transition("/music/b.flac", Player.MEDIA_ITEM_TRANSITION_REASON_SEEK)
        state(Player.STATE_BUFFERING)
        state(Player.STATE_READY, at = 500)

        lines.shouldBeEmpty()
    }

    @Test
    fun `buffering as the player moves on to the next song is logged as at its start`() {
        startPlaying("/music/a.flac")

        discontinuity(Player.DISCONTINUITY_REASON_AUTO_TRANSITION)
        transition("/music/b.flac", Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
        state(Player.STATE_BUFFERING, position = 0)
        state(Player.STATE_READY, at = 500)

        lines.size shouldBe 1
        lines.single() shouldStartWith "Rebuffered at song start for 500 ms position=0 ms loadedAhead=0 ms;"
    }

    @Test
    fun `buffering while paused is not logged`() {
        startPlaying("/music/a.flac")
        logger.onPlayWhenReadyChanged(eventTime(), false, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)

        state(Player.STATE_BUFFERING, position = 1_000)
        state(Player.STATE_READY, at = 500, position = 1_000)

        lines.shouldBeEmpty()
    }

    @Test
    fun `repeats in a song are counted and summed up when it ends`() {
        startPlaying("/music/a.flac")

        repeat(50) { logger.onAudioUnderrun(eventTime(position = 5_000), 1, 1, 1) }
        lines.size shouldBe 3

        transition("/music/b.flac", Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
        lines.drop(3).shouldContainExactly("Last song had 50 audio underruns and 0 rebuffers; only the first 3 of each were logged")

        logger.onAudioUnderrun(eventTime(position = 5_000), 1, 1, 1)
        lines.size shouldBe 5
    }

    @Test
    fun `no line names the song or where it is`() {
        startPlaying("https://music.example.com/Secret%20Song.flac?token=abc123")

        repeat(5) { logger.onAudioUnderrun(eventTime(position = 5_000), 1, 1, 1) }
        state(Player.STATE_BUFFERING, position = 5_000)
        state(Player.STATE_READY, at = 100, position = 5_000)
        logger.onPlayerReleased(eventTime())

        lines.size shouldBe 5
        lines.forEach { line ->
            listOf("Secret", "example", "abc123", "https").forEach { line shouldNotContain it }
        }
    }

    private fun startPlaying(uri: String) {
        logger.onPlayWhenReadyChanged(eventTime(), true, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
        transition(uri)
        val format = Format.Builder().setSampleMimeType(MimeTypes.AUDIO_FLAC).setSampleRate(96_000).setPcmEncoding(C.ENCODING_PCM_24BIT).build()
        val group = Tracks.Group(TrackGroup(format), false, intArrayOf(C.FORMAT_HANDLED), booleanArrayOf(true))
        logger.onTracksChanged(eventTime(), Tracks(listOf(group)))
        logger.onAudioDecoderInitialized(eventTime(), "c2.android.flac.decoder", 0, 0)
        state(Player.STATE_BUFFERING)
        state(Player.STATE_READY)
    }

    private fun transition(uri: String, reason: Int = Player.MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED) {
        val item = MediaItem.Builder().setUri(uri).setMediaMetadata(MediaMetadata.Builder().setTitle("Secret Song").build()).build()
        logger.onMediaItemTransition(eventTime(), item, reason)
    }

    private fun discontinuity(reason: Int) {
        val position = Player.PositionInfo(null, 0, null, null, 0, 0, 0, C.INDEX_UNSET, C.INDEX_UNSET)
        logger.onPositionDiscontinuity(eventTime(), position, position, reason)
    }

    private fun state(
        state: Int,
        at: Long = 0,
        position: Long = 0,
        buffered: Long = 0
    ) = logger.onPlaybackStateChanged(eventTime(at, position, buffered), state)

    private fun eventTime(at: Long = 0, position: Long = 0, buffered: Long = 0) = AnalyticsListener.EventTime(
        at,
        Timeline.EMPTY,
        0,
        MediaPeriodId(Any()),
        position,
        Timeline.EMPTY,
        0,
        MediaPeriodId(Any()),
        position,
        buffered
    )
}
