package com.simplecityapps.playback.spec

import android.media.AudioManager
import androidx.media3.common.Player
import com.simplecityapps.playback.PlaybackState
import com.simplecityapps.playback.queue.RepeatMode
import com.simplecityapps.playback.queue.ShuffleMode
import com.simplecityapps.playback.queue.shuffledIndices
import com.simplecityapps.playback.spec.PlaybackHarness.Companion.longSong
import com.simplecityapps.shuttle.model.Song
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.ints.shouldBeBetween
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.drop
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A rescan that moves the playing song's file keeps the song and its position (RS-73). */
@RunWith(RobolectricTestRunner::class)
class RestreamSpecTest {
    private var harness = PlaybackHarness()
    private val playback get() = harness.playbackOperations
    private val queue get() = harness.queueOperations
    private val songs = (1L..4L).map { longSong(it, DURATION_MS) }

    @After
    fun tearDown() {
        harness.release()
    }

    @Test
    fun `RS-73 a shuffled song keeps its place, position and the shuffled order`() {
        startPlaying()
        harness.run { queue.setShuffleMode(ShuffleMode.On, reshuffle = true) }
        repeat(2) {
            playback.skipToNext()
            awaitPlaying()
        }
        seek()

        assertKept(PlaybackState.Playing)
    }

    @Test
    fun `an unshuffled song keeps its position`() {
        startPlaying()
        skipToThird()
        seek()

        assertKept(PlaybackState.Playing)
    }

    @Test
    fun `a song repeating itself plays on`() {
        startPlaying()
        skipToThird()
        harness.run { queue.setRepeatMode(RepeatMode.One) }
        seek()

        assertKept(PlaybackState.Playing)
    }

    @Test
    fun `the last song plays on`() {
        startPlaying()
        repeat(3) {
            playback.skipToNext()
            awaitPlaying()
        }
        seek()

        assertKept(PlaybackState.Playing)
    }

    @Test
    fun `a paused song stays paused`() {
        startPlaying()
        skipToThird()
        seek()
        playback.pause()
        harness.idle()

        assertKept(PlaybackState.Paused)
    }

    @Test
    fun `a paused last song stays paused`() {
        startPlaying()
        repeat(3) {
            playback.skipToNext()
            awaitPlaying()
        }
        seek()
        playback.pause()
        harness.idle()

        assertKept(PlaybackState.Paused)
    }

    @Test
    fun `moving an earlier song neither seeks nor rebuffers the current one`() {
        startPlaying()
        skipToThird()
        seek()
        val states = harness.record(playback.playbackStateFlow.drop(1))
        val positions = harness.record(playback.progressFlow.drop(1))

        harness.run { queue.updateSongs(listOf(moved(songs[0]))) }

        states.shouldBeEmpty()
        positions.filterNotNull().filter { it.position < SEEK_MS }.shouldBeEmpty()
        harness.appPlayer.currentMediaItemIndex shouldBe 2
    }

    @Test
    fun `a player that played out stays ended and reports no end again`() {
        startPlaying()
        repeat(3) {
            playback.skipToNext()
            awaitPlaying()
        }
        playback.seekTo(DURATION_MS - 500)
        harness.runUntil { harness.appPlayer.playbackState == Player.STATE_ENDED }
        harness.idle()
        val ended = harness.record(playback.trackEndedFlow)

        harness.run { queue.updateSongs(listOf(moved(songs[3]))) }
        harness.idle()

        ended.shouldBeEmpty()
        harness.appPlayer.currentMediaItemIndex shouldBe 3
        harness.appPlayer.playbackState shouldBe Player.STATE_ENDED
        playback.playbackStateFlow.value shouldBe PlaybackState.Paused
    }

    @Test
    fun `a shuffled player that played out stays ended on the same song`() {
        startPlaying()
        harness.run { queue.setShuffleMode(ShuffleMode.On, reshuffle = true) }
        repeat(3) {
            playback.skipToNext()
            awaitPlaying()
        }
        playback.seekTo(DURATION_MS - 500)
        harness.runUntil { harness.appPlayer.playbackState == Player.STATE_ENDED }
        harness.idle()
        val current = queue.queueStateFlow.value.currentItem!!
        val shuffled = harness.appPlayer.shuffledIndices()

        harness.run { queue.updateSongs(listOf(moved(current.song))) }
        harness.idle()

        queue.queueStateFlow.value.currentItem?.uid shouldBe current.uid
        harness.appPlayer.shuffledIndices() shouldBe shuffled
        harness.appPlayer.playbackState shouldBe Player.STATE_ENDED
    }

    @Test
    fun `the first song repeating itself is never paused`() {
        startPlaying()
        harness.run { queue.setRepeatMode(RepeatMode.One) }
        seek()

        assertKept(PlaybackState.Playing)
    }

    @Test
    fun `the only song repeating itself is never paused`() {
        startPlaying(songs.take(1))
        harness.run { queue.setRepeatMode(RepeatMode.One) }
        seek()

        assertKept(PlaybackState.Playing)
    }

    @Test
    fun `a play still loading under repeat one starts`() {
        startPlaying(songs.take(1))
        harness.run { queue.setRepeatMode(RepeatMode.One) }
        playback.pause()
        harness.idle()
        var result: Result<Boolean>? = null

        playback.load(SEEK_MS, skipUnloadable = true, playWhenReady = true) { result = it }
        harness.run { queue.updateSongs(listOf(moved(songs[0]))) }
        awaitPlaying()

        result?.isSuccess shouldBe true
    }

    @Test
    fun `a song held by an interruption stays held`() {
        startPlaying()
        skipToThird()
        seek()
        harness.changeAudioFocus(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT)
        val requests = harness.audioFocus.requests

        harness.run { queue.updateSongs(listOf(moved(songs[2]))) }

        harness.audioFocus.requests shouldBe requests
        harness.appPlayer.playbackSuppressionReason shouldBe Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS
        playback.playbackStateFlow.value shouldBe PlaybackState.Paused
    }

    @Test
    fun `a crossfading song keeps its position`() {
        harness.release()
        harness = PlaybackHarness(crossfadeDurationMs = 5_000)
        harness.run { queue.setQueue(songs) }
        // A song that has loaded to its end is no longer clipped, so it's played only once it has been.
        harness.runUntil { harness.appPlayer.currentMediaItem?.clippingConfiguration?.endPositionMs == DURATION_MS - 5_000L }
        playback.play()
        awaitPlaying()
        seek()

        assertKept(PlaybackState.Playing)
    }

    private fun startPlaying(queued: List<Song> = songs) {
        harness.run { playback.addToQueue(queued) }
        awaitPlaying()
    }

    private fun awaitPlaying() {
        harness.idle()
        harness.runUntil { playback.playbackStateFlow.value == PlaybackState.Playing }
    }

    private fun skipToThird() {
        repeat(2) {
            playback.skipToNext()
            awaitPlaying()
        }
    }

    private fun seek() {
        playback.seekTo(SEEK_MS)
        awaitPlaying()
    }

    private fun moved(song: Song) = song.copy(path = longSong(song.id, DURATION_MS).path)

    /** Moves the current song's file, then checks that nothing but its stream changed. */
    private fun assertKept(state: PlaybackState) {
        val before = queue.queueStateFlow.value
        val current = before.currentItem!!
        val index = harness.appPlayer.currentMediaItemIndex
        val shuffled = harness.appPlayer.shuffledIndices()
        val position = playback.getProgress()!!
        val published = harness.record(queue.queueStateFlow.drop(1))
        val ended = harness.record(playback.trackEndedFlow)
        val pauses = harness.record(playback.pausePositionFlow)
        val progress = harness.record(playback.progressFlow.drop(1))
        val moved = moved(current.song)

        harness.run { queue.updateSongs(listOf(moved)) }

        harness.appPlayer.currentMediaItem?.localConfiguration?.uri.toString() shouldBe moved.path
        harness.appPlayer.currentMediaItemIndex shouldBe index
        harness.appPlayer.shuffledIndices() shouldBe shuffled
        published.map { it.currentItem?.uid } shouldBe listOf(current.uid)
        harness.runUntil { playback.playbackStateFlow.value == state }
        playback.getProgress()!!.shouldBeBetween(position, position + SLACK_MS)
        ended.shouldBeEmpty()
        // A pause or a tick on the way must not report another position, which would be saved or counted.
        pauses.shouldBeEmpty()
        progress.filterNotNull().filter { it.position < position }.shouldBeEmpty()
    }

    private companion object {
        const val DURATION_MS = 60_000
        const val SEEK_MS = 30_000
        const val SLACK_MS = 1_000
    }
}
