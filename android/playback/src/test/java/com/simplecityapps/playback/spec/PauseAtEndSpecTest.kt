package com.simplecityapps.playback.spec

import com.simplecityapps.playback.PlaybackState
import com.simplecityapps.playback.chromecast.FakeSongRepository
import com.simplecityapps.playback.queue.RepeatMode
import com.simplecityapps.playback.sleeptimer.SleepTimer
import com.simplecityapps.playback.spec.PlaybackHarness.Companion.TONE_1S
import com.simplecityapps.playback.spec.PlaybackHarness.Companion.longSong
import com.simplecityapps.playback.spec.PlaybackHarness.Companion.song
import com.simplecityapps.shuttle.model.Song
import io.kotest.matchers.shouldBe
import java.io.File
import java.net.URI
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.map
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** RS-69: what a pause at the end of a song leaves current, on the real ExoPlayer. */
@RunWith(RobolectricTestRunner::class)
class PauseAtEndSpecTest {
    /** Set before the harness is first used. */
    private var crossfadeDurationMs: Int? = null
    private val harness by lazy { PlaybackHarness(crossfadeDurationMs = crossfadeDurationMs) }
    private val playback get() = harness.playbackOperations
    private val queue get() = harness.queueOperations

    @After
    fun tearDown() {
        harness.release()
    }

    @Test
    fun `under repeat one the song stays current at its start`() {
        startPlaying(listOf(song(1, file = TONE_1S), song(2)))
        harness.run { queue.setRepeatMode(RepeatMode.One) }
        val ended = harness.record(playback.trackEndedFlow.map { it.song.id })

        pauseAtEnd()

        queue.queueStateFlow.value.currentItem?.song?.id shouldBe 1L
        playback.progressFlow.value?.position shouldBe 0
        playback.playbackStateFlow.value shouldBe PlaybackState.Paused
        ended shouldBe listOf(1L)
    }

    @Test
    fun `under shuffle the next song in the shuffled order becomes current`() {
        startPlaying((1L..5L).map { song(it, file = TONE_1S) })
        harness.run { queue.toggleShuffleMode() }
        val state = queue.queueStateFlow.value
        val following = state.items[state.currentPosition!! + 1].song

        pauseAtEnd()

        queue.queueStateFlow.value.currentItem?.song shouldBe following
        playback.playbackStateFlow.value shouldBe PlaybackState.Paused
    }

    @Test
    fun `after the last song it stays current and its end is reported once`() {
        startPlaying(listOf(song(1, file = TONE_1S)))
        val ended = harness.record(playback.trackEndedFlow.map { it.song.id })

        pauseAtEnd()

        queue.queueStateFlow.value.currentItem?.song?.id shouldBe 1L
        playback.playbackStateFlow.value shouldBe PlaybackState.Paused
        ended shouldBe listOf(1L)
    }

    @Test
    fun `an audiobook coming next is left at its stored place and resumes from it`() {
        startPlaying(listOf(song(1, file = TONE_1S), audiobook(2, playbackPosition = 12_000)))
        val pauses = harness.record(playback.pausePositionFlow)

        pauseAtEnd()

        playback.playbackStateFlow.value shouldBe PlaybackState.Paused
        playback.progressFlow.value?.position shouldBe 7_000
        pauses.filter { it.song.id == 2L && it.positionMs == 0 } shouldBe emptyList()

        playback.play()
        harness.runUntil { playback.playbackStateFlow.value == PlaybackState.Playing }
        check(playback.getProgress()!! >= 7_000)
    }

    @Test
    fun `a seek made before the pause is heard of leaves the song current`() {
        startPlaying(listOf(song(1, file = TONE_1S), song(2)))
        val ended = harness.record(playback.trackEndedFlow.map { it.song.id })

        // Runs as the pause is delivered, ahead of the move on: the player has paused, then been seeked.
        pauseAtEnd { playback.seekTo(0) }

        queue.queueStateFlow.value.currentItem?.song?.id shouldBe 1L
        ended shouldBe emptyList()
    }

    @Test
    fun `a song chosen before the pause is heard of stays current`() {
        startPlaying(listOf(song(1, file = TONE_1S), song(2), song(3), song(4)))
        val ended = harness.record(playback.trackEndedFlow.map { it.song.id })

        pauseAtEnd { queue.skipTo(2) }

        queue.queueStateFlow.value.currentItem?.song?.id shouldBe 3L
        ended shouldBe emptyList()
    }

    @Test
    fun `with crossfade on the song counts as played and the next is readied`() {
        startPlayingClipped()
        val ended = harness.record(playback.trackEndedFlow.map { it.song.id })

        pauseAtEnd()

        queue.queueStateFlow.value.currentItem?.song?.id shouldBe 2L
        playback.progressFlow.value?.position shouldBe 0
        playback.playbackStateFlow.value shouldBe PlaybackState.Paused
        ended shouldBe listOf(1L)
    }

    @Test
    fun `with crossfade on a pause asked for just before the fade counts the song as played and readies the next`() {
        startPlayingClipped()
        val ended = harness.record(playback.trackEndedFlow.map { it.song.id })

        harness.runAt(0, JUST_BEFORE_CLIP_END_MS) {}
        pauseAtEnd()

        queue.queueStateFlow.value.currentItem?.song?.id shouldBe 2L
        playback.progressFlow.value?.position shouldBe 0
        playback.playbackStateFlow.value shouldBe PlaybackState.Paused
        ended shouldBe listOf(1L)
    }

    @Test
    fun `with crossfade on under repeat one a pause asked for just before the fade counts the song as played`() {
        startPlayingClipped()
        harness.run { queue.setRepeatMode(RepeatMode.One) }
        val ended = harness.record(playback.trackEndedFlow.map { it.song.id })

        harness.runAt(0, JUST_BEFORE_CLIP_END_MS) {}
        pauseAtEnd()

        queue.queueStateFlow.value.currentItem?.song?.id shouldBe 1L
        playback.progressFlow.value?.position shouldBe 0
        playback.playbackStateFlow.value shouldBe PlaybackState.Paused
        ended shouldBe listOf(1L)
    }

    @Test
    fun `with crossfade on a song chosen before the pause is heard of stays current`() {
        startPlayingClipped()
        val ended = harness.record(playback.trackEndedFlow.map { it.song.id })

        harness.runAt(0, JUST_BEFORE_CLIP_END_MS) {}
        pauseAtEnd { queue.skipTo(2) }

        queue.queueStateFlow.value.currentItem?.song?.id shouldBe 3L
        ended shouldBe emptyList()
    }

    @Test
    fun `an audiobook readied by the pause is restored at its place`() {
        val songs = listOf(song(1, file = TONE_1S), audiobook(2, playbackPosition = 12_000))
        startPlaying(songs)

        pauseAtEnd()

        harness.playbackPreferenceManager.playbackPosition shouldBe 7_000

        val relaunched = PlaybackHarness(store = harness.store, songRepository = FakeSongRepository(songs))
        try {
            relaunched.restore()
            relaunched.runUntil { relaunched.playbackOperations.playbackStateFlow.value == PlaybackState.Paused }

            relaunched.queueOperations.queueStateFlow.value.currentItem?.song?.id shouldBe 2L
            relaunched.playbackOperations.getProgress() shouldBe 7_000
        } finally {
            relaunched.release()
        }
    }

    @Test
    fun `a sleep timer to the end of the song is off once it has paused`() {
        startPlaying(listOf(song(1, file = TONE_1S), song(2)))
        val timer = sleepTimer()

        timer.startTimer(delay = 0, playToEnd = true)
        harness.runUntil { queue.queueStateFlow.value.currentItem?.song?.id == 2L }
        harness.idle()

        timer.timeRemaining() shouldBe null
        playback.playbackStateFlow.value shouldBe PlaybackState.Paused
    }

    @Test
    fun `a sleep timer to the end of the work is off once it has paused`() {
        startPlaying(listOf(song(1, file = TONE_1S), song(2)))
        val timer = sleepTimer()

        timer.startTimerAtEndOfWork()
        harness.runUntil { queue.queueStateFlow.value.currentItem?.song?.id == 2L }
        harness.idle()

        timer.timeRemaining() shouldBe null
        timer.atEndOfWork.value shouldBe false
    }

    private fun sleepTimer() = SleepTimer(playback, queue, CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate))

    private fun startPlaying(songs: List<Song>) {
        harness.run { playback.addToQueue(songs) }
        harness.runUntil { playback.playbackStateFlow.value == PlaybackState.Playing }
    }

    /** Plays the first of four 10 s songs, clipped to end 2 s early for the crossfade. */
    private fun startPlayingClipped() {
        crossfadeDurationMs = 2_000
        harness.run { queue.setQueue((1L..4L).map { longSong(it, durationMs = 10_000) }) }
        // A song that has loaded to its end is no longer clipped, so it's played only once it has been
        harness.runUntil { harness.appPlayer.currentMediaItem?.clippingConfiguration?.endPositionMs == 8_000L }
        playback.play()
        harness.runUntil { playback.playbackStateFlow.value == PlaybackState.Playing }
    }

    private fun pauseAtEnd(onPause: () -> Unit = {}) {
        var paused = false
        harness.launch {
            playback.pauseAtEndOfItem()
            onPause()
            paused = true
        }
        harness.runUntil { paused }
        harness.idle()
    }

    /** A 20 s audiobook, which its path makes it. */
    private fun audiobook(
        id: Long,
        playbackPosition: Int
    ): Song {
        val silence = longSong(id, durationMs = 20_000)
        val file = File.createTempFile("audiobook", ".wav").apply { deleteOnExit() }
        File(URI(silence.path)).copyTo(file, overwrite = true)
        return silence.copy(path = file.toURI().toString(), playbackPosition = playbackPosition)
    }

    private companion object {
        /** Too late for the player to play the clipped-off tail: it stops at the clip's end, not the song's. */
        const val JUST_BEFORE_CLIP_END_MS = 7_950L
    }
}
