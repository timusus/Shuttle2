package com.simplecityapps.playback.spec

import androidx.media3.common.Player
import com.simplecityapps.playback.AppPlayer
import com.simplecityapps.playback.PlaybackState
import com.simplecityapps.playback.chromecast.FakeSongRepository
import com.simplecityapps.playback.fakes.RecordingFatalErrors
import com.simplecityapps.playback.mediasession.SessionPlayer
import com.simplecityapps.playback.spec.PlaybackHarness.Companion.BYTES_PER_MS
import com.simplecityapps.playback.spec.PlaybackHarness.Companion.TONE_2S_MS
import com.simplecityapps.playback.spec.PlaybackHarness.Companion.song
import com.simplecityapps.playback.spec.PlaybackHarness.Companion.unresolvableSong
import com.simplecityapps.shuttle.model.Song
import io.kotest.matchers.ints.shouldBeBetween
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Seeking through the app's player, [AppPlayer], which only does what its available commands allow. */
@RunWith(RobolectricTestRunner::class)
class SeekSpecTest {
    private val harness =
        PlaybackHarness(
            songRepository = FakeSongRepository(emptyList()),
            activePlayer = { local -> AppPlayer(local, RecordingFatalErrors(), castPlayer = null) }
        )
    private val playback = harness.playbackOperations
    private val queue = harness.queueOperations
    private val sessionScope = CoroutineScope(Dispatchers.Main.immediate)

    @After
    fun tearDown() {
        sessionScope.cancel()
        harness.release()
    }

    /** Loads [songs] paused, as a restore does, leaving the player where the first one's load ended. */
    private fun loadPaused(vararg songs: Song) {
        var result: Result<Boolean>? = null
        harness.run { queue.setQueue(songs.toList()) }
        playback.load(skipUnloadable = false) { result = it }
        harness.runUntil { result != null }
        harness.idle()
    }

    private fun playToEnd() {
        val ended = harness.record(playback.trackEndedFlow.map { it.song })
        playback.play()
        harness.runUntil { ended.isNotEmpty() }
    }

    private fun audioShouldStartAt(positionMs: Int) {
        val expected = (TONE_2S_MS - positionMs) * BYTES_PER_MS
        harness.audioOutput().size.shouldBeBetween(expected - 50 * BYTES_PER_MS, expected + 50 * BYTES_PER_MS)
    }

    @Test
    fun `a seek on a paused song that failed to load is kept for when it's played`() {
        loadPaused(unresolvableSong(1))

        playback.seekTo(1_000)
        harness.idle()

        playback.getProgress() shouldBe 1_000
        playback.progressFlow.value!!.position shouldBe 1_000
        harness.playbackPreferenceManager.playbackPosition shouldBe 1_000
        playback.playbackStateFlow.value shouldBe PlaybackState.Paused
        harness.appPlayer.playbackState shouldBe Player.STATE_IDLE
        harness.appPlayer.playWhenReady shouldBe false
        harness.appPlayer.playerError.shouldNotBeNull()
        playback.loadFailure.value.shouldNotBeNull()

        harness.isServerReachable = true
        playToEnd()

        audioShouldStartAt(1_000)
    }

    @Test
    fun `a seek to another item while the player is idle keeps the position without loading it`() {
        val second = unresolvableSong(2)
        loadPaused(unresolvableSong(1), second)

        queue.skipTo(1)
        playback.seekTo(1_000)
        harness.idle()

        queue.queueStateFlow.value.currentItem?.song shouldBe second
        playback.getProgress() shouldBe 1_000
        harness.playbackPreferenceManager.playbackPosition shouldBe 1_000
        harness.appPlayer.playbackState shouldBe Player.STATE_IDLE
        playback.playbackStateFlow.value shouldBe PlaybackState.Paused
    }

    @Test
    fun `a seek after a restored song failed to load still shows a controller no player error`() {
        val controllerView = SessionPlayer(harness.appPlayer, playback, queue, sessionScope, MutableStateFlow(false), playback::isRestoring)
        loadPaused(unresolvableSong(1))

        playback.seekTo(1_000)
        harness.idle()

        playback.getProgress() shouldBe 1_000
        controllerView.playerError shouldBe null
        harness.appPlayer.playerError.shouldNotBeNull()
    }

    @Test
    fun `a seek on a paused song that loaded moves to the new position`() {
        loadPaused(song(1))

        playback.seekTo(1_000)
        harness.idle()

        playback.getProgress() shouldBe 1_000
        harness.playbackPreferenceManager.playbackPosition shouldBe 1_000
        playback.playbackStateFlow.value shouldBe PlaybackState.Paused
    }
}
