package com.simplecityapps.playback.spec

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
    private val harness = PlaybackHarness()
    private val playback = harness.playbackOperations
    private val queue = harness.queueOperations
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

    private fun startPlaying() {
        harness.run { playback.addToQueue(songs) }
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
        val moved = moved(current.song)

        harness.run { queue.updateSongs(listOf(moved)) }

        harness.appPlayer.currentMediaItem?.localConfiguration?.uri.toString() shouldBe moved.path
        harness.appPlayer.currentMediaItemIndex shouldBe index
        harness.appPlayer.shuffledIndices() shouldBe shuffled
        published.map { it.currentItem?.uid } shouldBe listOf(current.uid)
        harness.runUntil { playback.playbackStateFlow.value == state }
        playback.getProgress()!!.shouldBeBetween(position, position + SLACK_MS)
        ended.shouldBeEmpty()
        // A pause on the way must not report another position of this song, which would be saved as its place.
        pauses.filter { it.song.id == current.song.id && it.positionMs < position }.shouldBeEmpty()
    }

    private companion object {
        const val DURATION_MS = 60_000
        const val SEEK_MS = 30_000
        const val SLACK_MS = 1_000
    }
}
