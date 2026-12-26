package com.simplecityapps.shuttle.shared.playback

import com.simplecityapps.fakes.FakePlayHistoryRepository
import com.simplecityapps.fakes.FakeSongRepository
import com.simplecityapps.playback.PlaybackPolicy
import com.simplecityapps.playback.PlaybackState
import com.simplecityapps.playback.queue.RepeatMode
import com.simplecityapps.playback.sleeptimer.SleepTimer
import com.simplecityapps.shuttle.playback.RecordPlays
import io.kotest.matchers.shouldBe
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

/** What the sleep timer's "end of song" leaves behind: the play counted and the next song ready. */
@OptIn(ExperimentalCoroutinesApi::class)
class IosPlayerControllerPauseAtEndTest : IosPlayerControllerTestBase() {
    private val songs = FakeSongRepository()
    private val history = FakePlayHistoryRepository()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun TestScope.recordPlays(controller: IosPlayerController) = RecordPlays(
        controller,
        controller.queueOperations,
        songs,
        history,
        backgroundScope,
        UnconfinedTestDispatcher(testScheduler)
    ) { Instant.parse("2026-09-28T08:00:00Z") }.start()

    /** Plays the current song, [a], to its end with a pause asked for there. */
    private fun TestScope.playOutWithPause(controller: IosPlayerController) {
        engine.duration = a.duration.toLong()
        engine.tick(1_000)
        pauseAtEnd(controller)
        engine.tick(a.duration.toLong() - 1_000)
        engine.finishTrack()
        engine.settle()
    }

    @Test
    fun `the finished play is counted once and marked complete`() = test { controller ->
        recordPlays(controller)
        controller.start(listOf(a, b, c))

        playOutWithPause(controller)

        songs.playedThroughSongs.toList() shouldBe listOf(1L)
        history.plays.map { it.songId to it.completed } shouldBe listOf(1L to true)
    }

    @Test
    fun `play afterwards starts the next song from its start`() = test { controller ->
        controller.start(listOf(a, b, c))
        playOutWithPause(controller)
        engine.clearCalls()

        controller.play()
        engine.settle()

        engine.calls shouldBe listOf("play")
        controller.currentSong shouldBe b
        controller.progressFlow.value?.position shouldBe 0
        controller.playbackState() shouldBe PlaybackState.Playing
    }

    @Test
    fun `an audiobook coming next keeps its place and resumes from it`() = test { controller ->
        val book = song(2, path = "/audiobook/1.mp3", playbackPosition = 150_000)
        recordPlays(controller)
        controller.start(listOf(a, book))

        playOutWithPause(controller)

        controller.playbackState() shouldBe PlaybackState.Paused
        controller.progressFlow.value?.position shouldBe 145_000
        songs.playbackPositions.filter { it.first == book.id } shouldBe emptyList()

        controller.play()
        engine.settle()
        controller.currentSong shouldBe book
        controller.progressFlow.value?.position shouldBe 145_000
    }

    @Test
    fun `the next song starts from its own start whatever position is saved`() = run {
        var saved: Int? = null
        test(resumePosition = { saved ?: PlaybackPolicy.startOf(it) }) { controller ->
            controller.start(listOf(a, b))
            saved = 90_000

            playOutWithPause(controller)

            controller.currentSong shouldBe b
            controller.progressFlow.value?.position shouldBe 0
        }
    }

    @Test
    fun `under repeat one the song stays current at its start`() = test { controller ->
        recordPlays(controller)
        controller.start(listOf(a, b))
        controller.queueOperations.setRepeatMode(RepeatMode.One)

        playOutWithPause(controller)

        controller.currentSong shouldBe a
        controller.progressFlow.value?.position shouldBe 0
        controller.playbackState() shouldBe PlaybackState.Paused
        songs.playedThroughSongs.toList() shouldBe listOf(1L)
        songs.playbackPositions.toList() shouldBe emptyList()
    }

    @Test
    fun `under shuffle the next song in the shuffled order becomes current`() = test { controller ->
        controller.start(listOf(a, b, c, d, e))
        controller.queueOperations.toggleShuffleMode()
        engine.settle()
        val state = controller.queueOperations.queueStateFlow.value
        val following = state.items[state.currentPosition!! + 1].song

        playOutWithPause(controller)

        controller.currentSong shouldBe following
        controller.progressFlow.value?.position shouldBe 0
        controller.playbackState() shouldBe PlaybackState.Paused
    }

    @Test
    fun `the last song's end is reported once and it stays current`() = test { controller ->
        recordPlays(controller)
        val ended = collect(controller.trackEndedFlow)
        controller.start(listOf(a))

        playOutWithPause(controller)

        ended.map { it.song } shouldBe listOf(a)
        songs.playedThroughSongs.toList() shouldBe listOf(1L)
        controller.currentSong shouldBe a
        controller.playbackState() shouldBe PlaybackState.Paused
    }

    @Test
    fun `a sleep timer to the end of the song is off once it has paused`() = test { controller ->
        val timer = SleepTimer(controller, controller.queueOperations, backgroundScope, UnconfinedTestDispatcher(testScheduler))
        controller.start(listOf(a, b))

        timer.startTimer(delay = 0, playToEnd = true)
        testScheduler.runCurrent()
        engine.finishTrack()
        engine.settle()

        timer.timeRemaining() shouldBe null
        controller.currentSong shouldBe b
    }

    @Test
    fun `a sleep timer to the end of the work is off once it has paused`() = test { controller ->
        val timer = SleepTimer(controller, controller.queueOperations, backgroundScope, UnconfinedTestDispatcher(testScheduler))
        controller.start(listOf(a, b))

        timer.startTimerAtEndOfWork()
        testScheduler.runCurrent()
        engine.finishTrack()
        engine.settle()

        timer.timeRemaining() shouldBe null
        timer.atEndOfWork.value shouldBe false
        controller.currentSong shouldBe b
    }
}
