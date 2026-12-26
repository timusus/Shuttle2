package com.simplecityapps.shuttle.playback

import com.simplecityapps.createSong
import com.simplecityapps.fakes.FakePlayHistoryRepository
import com.simplecityapps.fakes.FakePlaybackOperations
import com.simplecityapps.fakes.FakeQueueOperations
import com.simplecityapps.fakes.FakeSongRepository
import com.simplecityapps.playback.PlaybackProgress
import com.simplecityapps.playback.PlaybackState
import com.simplecityapps.playback.SongPosition
import com.simplecityapps.playback.TrackEnd
import com.simplecityapps.playback.queue.QueueItem
import com.simplecityapps.playback.queue.QueueState
import com.simplecityapps.shuttle.model.PlayContext
import com.simplecityapps.shuttle.model.Song
import io.kotest.matchers.shouldBe
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

class RecordPlaysTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val playbackOperations = FakePlaybackOperations()
    private val queueOperations = FakeQueueOperations()
    private val songRepository = FakeSongRepository()
    private val playHistory = FakePlayHistoryRepository()
    private var now = Instant.parse("2026-09-28T08:00:00Z")

    private val recordPlays = RecordPlays(playbackOperations, queueOperations, songRepository, playHistory, scope, dispatcher) { now }

    private val album = PlayContext.Genre("Jazz")
    private val first = createSong(id = 1, duration = 200_000)
    private val second = createSong(id = 2, duration = 200_000)
    private val book = createSong(id = 10, duration = 200_000, path = "/audiobook/1.mp3")
    private val otherBook = createSong(id = 11, duration = 200_000, path = "/audiobook/2.mp3")

    /** [book] left at 150 s and merged with [bookCopy], never played, and the same as playback falls back to that copy. */
    private val bookCopy = createSong(id = 12, duration = 200_000, path = "/other/audiobook/1.mp3")
    private val leftBook = book.copy(playbackPosition = 150_000, lastPlayed = now)
    private val mergedBook = leftBook.copy(copies = listOf(leftBook, bookCopy))
    private val fallbackBook = bookCopy.copy(copies = mergedBook.copies)
    private var songDataVersion = 0L

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @AfterTest
    fun tearDown() {
        scope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `a track end records the song as played through`() {
        recordPlays.start()

        playbackOperations.trackEndedFlow.tryEmit(TrackEnd(40, createSong(id = 4, duration = 200_000)))
        playbackOperations.trackEndedFlow.tryEmit(TrackEnd(40, createSong(id = 4, duration = 200_000)))

        songRepository.playedThroughSongs.toList() shouldBe listOf(4L, 4L)
        songRepository.playbackPositions.toList() shouldBe emptyList()
    }

    @Test
    fun `a pause records the song's position`() {
        recordPlays.start()
        setCurrent(uid = 1, first)
        playTo(40_000)

        pause(first, 42_000)

        songRepository.playbackPositions.toList() shouldBe listOf(1L to 42_000)
        songRepository.playedThroughSongs.toList() shouldBe emptyList()
    }

    @Test
    fun `a pause before the file has played is ignored`() {
        recordPlays.start()
        setCurrent(uid = 1, first)
        playbackOperations.progressFlow.value = PlaybackProgress(0, 200_000)

        pause(first, 0)

        songRepository.playbackPositions.toList() shouldBe emptyList()
    }

    @Test
    fun `an audiobook's place is saved every 30 seconds of play`() {
        recordPlays.start()
        setCurrent(uid = 1, book)

        playTo(20_000)
        songRepository.playbackPositions.toList() shouldBe emptyList()
        playTo(70_000, from = 20_000)

        songRepository.playbackPositions.toList() shouldBe listOf(10L to 30_000, 10L to 60_000)
    }

    @Test
    fun `an ordinary song gets no periodic writes - nor one on being skipped`() {
        recordPlays.start()
        setCurrent(uid = 1, first)
        playTo(90_000)

        setCurrent(uid = 2, second)

        songRepository.playbackPositions.toList() shouldBe emptyList()
    }

    @Test
    fun `skipping a playing audiobook saves the place last heard`() {
        recordPlays.start()
        setCurrent(uid = 1, book)
        playTo(40_000)

        setCurrent(uid = 2, second)

        songRepository.playbackPositions.toList().last() shouldBe (10L to 40_000)
    }

    @Test
    fun `the next file's 0 arriving before the queue moves overwrites neither file's place`() {
        recordPlays.start()
        setCurrent(uid = 1, book)
        playTo(40_000)

        playbackOperations.progressFlow.value = PlaybackProgress(0, 200_000)
        setCurrent(uid = 2, otherBook)
        pause(otherBook, 0)
        setCurrent(uid = 3, second)

        songRepository.playbackPositions.toList().toSet() shouldBe setOf(10L to 30_000, 10L to 40_000)
        songRepository.playbackPositions.toList().last() shouldBe (10L to 40_000)
    }

    @Test
    fun `an earlier place than the stored one is saved only after 30 seconds are heard`() {
        val left = book.copy(playbackPosition = 150_000)
        recordPlays.start()
        setCurrent(uid = 1, left)
        playTo(20_000)
        pause(left, 20_000)
        setCurrent(uid = 2, second)
        songRepository.playbackPositions.toList() shouldBe emptyList()

        setCurrent(uid = 3, left)
        playTo(30_000)

        songRepository.playbackPositions.toList() shouldBe listOf(10L to 30_000)
    }

    @Test
    fun `leaving just after a jump back to the start keeps the place from before the jump`() {
        recordPlays.start()
        setCurrent(uid = 1, book)
        playTo(150_000, from = 100_000)
        playTo(1_000, step = 1_000)

        setCurrent(uid = 2, second)

        songRepository.playbackPositions.toList().last() shouldBe (10L to 150_000)
    }

    @Test
    fun `pausing just after a jump back to the start keeps the place from before the jump`() {
        recordPlays.start()
        setCurrent(uid = 1, book)
        playTo(150_000, from = 100_000)
        playTo(1_000, step = 1_000)

        pause(book, 1_000)

        songRepository.playbackPositions.toList().last() shouldBe (10L to 150_000)
    }

    @Test
    fun `a periodic save waits for 30 seconds of play after a jump back`() {
        recordPlays.start()
        setCurrent(uid = 1, book)
        playTo(150_000, from = 100_000)

        playTo(20_000)
        songRepository.playbackPositions.toList().last() shouldBe (10L to 150_000)

        playTo(30_000, from = 20_000)
        songRepository.playbackPositions.toList().last() shouldBe (10L to 30_000)
    }

    @Test
    fun `pausing straight after a forward seek saves where it was sought to`() {
        recordPlays.start()
        setCurrent(uid = 1, book)
        playTo(40_000)
        play(150_000)

        pause(book, 150_000)

        songRepository.playbackPositions.toList().last() shouldBe (10L to 150_000)
    }

    @Test
    fun `a pause after playback falls back to another copy records that copy's position`() {
        val copy = createSong(id = 3, duration = 200_000)
        recordPlays.start()
        setCurrent(uid = 1, first)
        playTo(40_000)
        setCurrent(uid = 1, copy)

        pause(copy, 42_000)

        songRepository.playbackPositions.toList() shouldBe listOf(3L to 42_000)
    }

    @Test
    fun `leaving a paused audiobook keeps the place it was sought to`() {
        recordPlays.start()
        setCurrent(uid = 1, book)
        playTo(40_000)
        play(150_000)
        pause(book, 150_000)

        setCurrent(uid = 2, second)

        songRepository.playbackPositions.toList().last() shouldBe (10L to 150_000)
    }

    @Test
    fun `a small seek back while paused keeps the place it was sought to`() {
        recordPlays.start()
        setCurrent(uid = 1, book)
        playTo(40_000)
        play(150_000)
        pause(book, 150_000)

        playbackOperations.progressFlow.value = PlaybackProgress(135_000, 200_000)
        songRepository.playbackPositions.toList().last() shouldBe (10L to 150_000)
        play(135_000, 136_000)
        setCurrent(uid = 2, second)

        songRepository.playbackPositions.toList().last() shouldBe (10L to 150_000)
    }

    @Test
    fun `an audiobook whose first copy fails to open keeps its place on pausing or leaving the next copy`() {
        recordPlays.start()
        setCurrent(uid = 1, mergedBook)
        setCurrent(uid = 1, fallbackBook)
        playTo(1_000, step = 1_000)

        pause(fallbackBook, 1_000)
        setCurrent(uid = 2, second)

        songRepository.playbackPositions.toList() shouldBe emptyList()
    }

    @Test
    fun `an audiobook that fell back to another copy before it became current keeps its place`() {
        recordPlays.start()
        setCurrent(uid = 1, fallbackBook)
        playTo(1_000, step = 1_000)

        pause(fallbackBook, 1_000)
        setCurrent(uid = 2, second)

        songRepository.playbackPositions.toList() shouldBe emptyList()
    }

    @Test
    fun `an audiobook falling back to another copy after a jump back keeps the place from before the jump`() {
        val unplayed = book.copy(copies = listOf(book, bookCopy))
        recordPlays.start()
        setCurrent(uid = 1, unplayed)
        playTo(150_000)
        playbackOperations.progressFlow.value = PlaybackProgress(0, 200_000)
        setCurrent(uid = 1, bookCopy.copy(copies = unplayed.copies))
        playTo(1_000, step = 1_000)

        setCurrent(uid = 2, second)

        songRepository.playbackPositions.toList().last() shouldBe (10L to 150_000)
    }

    @Test
    fun `an audiobook's place carries to a copy that was only found after the place was saved`() {
        recordPlays.start()
        setCurrent(uid = 1, book)
        playTo(150_000)
        playbackOperations.progressFlow.value = PlaybackProgress(0, 200_000)
        // The refreshed queue, then the fallback.
        setCurrent(uid = 1, book.copy(copies = listOf(book, bookCopy)))
        setCurrent(uid = 1, bookCopy.copy(copies = listOf(book, bookCopy)))
        playTo(1_000, step = 1_000)

        setCurrent(uid = 2, second)

        songRepository.playbackPositions.toList().last() shouldBe (10L to 150_000)
    }

    @Test
    fun `an audiobook's copy whose own path doesn't say it is one keeps the place`() {
        val streamed = createSong(id = 13, duration = 200_000, path = "jellyfin://item/13").copy(copies = mergedBook.copies)
        recordPlays.start()
        setCurrent(uid = 1, mergedBook)
        setCurrent(uid = 1, streamed)
        playTo(1_000, step = 1_000)

        pause(streamed, 1_000)
        songRepository.playbackPositions.toList() shouldBe emptyList()

        playTo(30_000)
        songRepository.playbackPositions.toList() shouldBe listOf(13L to 30_000)
    }

    @Test
    fun `an earlier place saved on one copy is the one its other copies go on from`() {
        recordPlays.start()
        setCurrent(uid = 1, mergedBook)
        setCurrent(uid = 1, fallbackBook)
        playTo(30_000)

        setCurrent(uid = 2, mergedBook)
        play(25_000, 35_000)
        pause(mergedBook, 35_000)

        songRepository.playbackPositions.toList().distinct() shouldBe listOf(12L to 30_000, 10L to 35_000)
    }

    @Test
    fun `a copy finished long ago doesn't hold back the place of the copy played since`() {
        val finished = book.copy(playbackPosition = 200_000, lastPlayed = now - 5.minutes)
        val since = bookCopy.copy(playbackPosition = 20_000, lastPlayed = now)
        val merged = finished.copy(playbackPosition = 20_000, lastPlayed = now, copies = listOf(finished, since))
        recordPlays.start()
        setCurrent(uid = 1, finished.copy(copies = merged.copies))
        play(20_000, 25_000)

        pause(finished, 25_000)

        songRepository.playbackPositions.toList() shouldBe listOf(10L to 25_000)
    }

    @Test
    fun `a place saved again on a copy is the one the others are measured against`() {
        recordPlays.start()
        setCurrent(uid = 1, mergedBook.copy(playbackPosition = 0, copies = listOf(book, bookCopy)))
        playTo(60_000)
        setCurrent(uid = 2, fallbackBook.copy(copies = listOf(book, bookCopy)))
        playTo(150_000)
        setCurrent(uid = 3, book.copy(copies = listOf(book, bookCopy)))
        playTo(40_000)
        setCurrent(uid = 4, fallbackBook.copy(copies = listOf(book, bookCopy)))
        play(45_000, 50_000)

        pause(bookCopy, 50_000)

        songRepository.playbackPositions.toList().last() shouldBe (12L to 50_000)
    }

    @Test
    fun `starting a finished audiobook again briefly leaves it finished`() {
        recordPlays.start()
        setCurrent(uid = 1, book)
        playTo(200_000)
        playbackOperations.trackEndedFlow.tryEmit(TrackEnd(1, book))
        val saved = songRepository.playbackPositions.toList()

        playTo(20_000)
        setCurrent(uid = 2, second)

        songRepository.playbackPositions.toList() shouldBe saved
    }

    @Test
    fun `nothing is recorded before it starts`() {
        playbackOperations.trackEndedFlow.tryEmit(TrackEnd(60, createSong(id = 6)))
        recordPlays.start()

        songRepository.playedThroughSongs.toList() shouldBe emptyList()
        playHistory.plays shouldBe emptyList()
    }

    @Test
    fun `a play is written as it reaches half the song - before the next song starts - in the queue's context`() {
        queueOperations.playContext = album
        recordPlays.start()
        setCurrent(uid = 1, first)
        val startedAt = now
        now = startedAt + 5.minutes

        playTo(90_000)
        playHistory.plays shouldBe emptyList()
        playTo(100_000, from = 90_000)

        playHistory.plays shouldBe listOf(FakePlayHistoryRepository.Play(1, startedAt, 100_000, false, album))
    }

    @Test
    fun `its track end marks the play completed - listened to in all - writing nothing more`() {
        recordPlays.start()
        setCurrent(uid = 1, first)
        playTo(200_000)

        playbackOperations.trackEndedFlow.tryEmit(TrackEnd(1, first))
        setCurrent(uid = 2, second)
        dispatcher.scheduler.advanceTimeBy(RecordPlays.TRACK_END_GRACE_MS * 2)

        playHistory.plays.map { Triple(it.songId, it.listenedMs, it.completed) } shouldBe listOf(Triple(1L, 200_000L, true))
    }

    @Test
    fun `a late track end for an earlier copy of the same song does not complete the copy playing now`() {
        recordPlays.start()
        setCurrent(uid = 1, first)
        playTo(200_000)
        setCurrent(uid = 2, first)
        playTo(200_000)
        setCurrent(uid = 3, first)

        playbackOperations.trackEndedFlow.tryEmit(TrackEnd(1, first))

        playHistory.plays.map { Triple(it.songId, it.listenedMs, it.completed) } shouldBe listOf(Triple(1L, 100_000L, false), Triple(1L, 100_000L, false))
    }

    @Test
    fun `a track end after the queue has moved on still completes the play`() {
        recordPlays.start()
        setCurrent(uid = 1, first)
        playTo(200_000)

        setCurrent(uid = 2, second)
        playbackOperations.trackEndedFlow.tryEmit(TrackEnd(1, first))

        playHistory.plays.map { it.songId to it.completed } shouldBe listOf(1L to true)
    }

    @Test
    fun `a skip before the threshold writes nothing`() {
        recordPlays.start()
        setCurrent(uid = 1, first)
        playTo(90_000)

        setCurrent(uid = 2, second)
        dispatcher.scheduler.advanceTimeBy(RecordPlays.TRACK_END_GRACE_MS * 2)

        playHistory.plays shouldBe emptyList()
    }

    @Test
    fun `a seek past the threshold writes the play once - and a seek isn't listening`() {
        recordPlays.start()
        setCurrent(uid = 1, first)
        play(0, 10_000, 150_000, 160_000)
        // Back before the threshold and past it again: the same play.
        play(20_000, 30_000, 120_000, 130_000)

        playHistory.plays.map { it.songId to it.listenedMs } shouldBe listOf(1L to 10_000L)
    }

    @Test
    fun `reaching the threshold while paused doesn't count until playing - and a song resumed past it isn't counted again`() {
        recordPlays.start()
        setCurrent(uid = 1, first)
        playbackOperations.playbackStateFlow.value = PlaybackState.Paused
        playbackOperations.progressFlow.value = PlaybackProgress(10_000, 200_000)
        playbackOperations.progressFlow.value = PlaybackProgress(150_000, 200_000)
        playHistory.plays shouldBe emptyList()
        play(151_000)
        playHistory.plays.size shouldBe 1

        // After a restart, say: the next song picks up where it was left, past its threshold.
        setCurrent(uid = 2, second)
        play(150_000, 160_000, 200_000)

        playHistory.plays.map { it.songId } shouldBe listOf(1L)
    }

    @Test
    fun `each time a song repeats is a play`() {
        recordPlays.start()
        setCurrent(uid = 1, first)
        playTo(200_000)
        playbackOperations.trackEndedFlow.tryEmit(TrackEnd(1, first))
        playTo(200_000)
        playbackOperations.trackEndedFlow.tryEmit(TrackEnd(1, first))
        playTo(120_000)

        playHistory.plays.map { it.listenedMs to it.completed } shouldBe listOf(200_000L to true, 200_000L to true, 100_000L to false)
    }

    @Test
    fun `the last song in the queue is written - then completed when it plays out`() {
        recordPlays.start()
        setCurrent(uid = 1, first)
        playTo(120_000)

        playHistory.plays.map { it.completed } shouldBe listOf(false)

        playTo(200_000, from = 120_000)
        playbackOperations.trackEndedFlow.tryEmit(TrackEnd(1, first))
        playbackOperations.playbackStateFlow.value = PlaybackState.Paused

        playHistory.plays.map { it.completed } shouldBe listOf(true)
    }

    @Test
    fun `each play has the context its queue had when it became current`() {
        queueOperations.playContext = album
        recordPlays.start()
        setCurrent(uid = 1, first)
        // The queue's context changing later doesn't change the play's.
        queueOperations.playContext = PlayContext.None
        playTo(100_000)
        val playlist = PlayContext.Playlist(7)
        queueOperations.playContext = playlist
        setCurrent(uid = 2, second)
        playTo(100_000)

        playHistory.plays.map { it.songId to it.context } shouldBe listOf(1L to album, 2L to playlist)
    }

    @Test
    fun `a long song counts at 4 minutes and one under 30 seconds never counts`() {
        val long = createSong(id = 3, duration = 600_000)
        val short = createSong(id = 4, duration = 29_000)
        recordPlays.start()
        setCurrent(uid = 1, long)
        playTo(230_000, durationMs = 600_000)
        playHistory.plays shouldBe emptyList()
        playTo(240_000, from = 230_000, durationMs = 600_000)
        playHistory.plays.map { it.songId } shouldBe listOf(3L)

        setCurrent(uid = 2, short)
        playTo(29_000, step = 1_000, durationMs = 29_000)
        playbackOperations.trackEndedFlow.tryEmit(TrackEnd(2, short))

        playHistory.plays.map { it.songId } shouldBe listOf(3L)
    }

    private fun setCurrent(
        uid: Long,
        song: Song
    ) {
        val item = QueueItem(uid, song, isCurrent = true)
        // Items compare by uid, so the real queue bumps this to publish a replaced song.
        queueOperations.queueStateFlow.value = QueueState(items = listOf(item), currentItem = item, currentPosition = 0, songDataVersion = ++songDataVersion)
    }

    private fun pause(
        song: Song,
        positionMs: Int
    ) {
        playbackOperations.playbackStateFlow.value = PlaybackState.Paused
        playbackOperations.pausePositionFlow.tryEmit(SongPosition(song, positionMs))
    }

    private fun play(vararg positions: Int) {
        playbackOperations.playbackStateFlow.value = PlaybackState.Playing
        positions.forEach { position -> playbackOperations.progressFlow.value = PlaybackProgress(position, 200_000) }
    }

    /** Plays from [from] to [to] in ticks of [step]. */
    private fun playTo(
        to: Int,
        from: Int = 0,
        step: Int = 10_000,
        durationMs: Int = 200_000
    ) {
        playbackOperations.playbackStateFlow.value = PlaybackState.Playing
        (from..to step step).forEach { position -> playbackOperations.progressFlow.value = PlaybackProgress(position, durationMs) }
    }
}
