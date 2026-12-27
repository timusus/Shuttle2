package com.simplecityapps.shuttle.playback

import com.simplecityapps.createSong
import com.simplecityapps.fakes.FakePlayHistoryRepository
import com.simplecityapps.fakes.FakePlaybackOperations
import com.simplecityapps.fakes.FakeQueueOperations
import com.simplecityapps.mediaprovider.repository.playhistory.ResumePoint
import com.simplecityapps.playback.PlaybackProgress
import com.simplecityapps.playback.PlaybackState
import com.simplecityapps.playback.SongPosition
import com.simplecityapps.playback.TrackEnd
import com.simplecityapps.playback.queue.QueueItem
import com.simplecityapps.playback.queue.QueueState
import com.simplecityapps.playback.queue.RepeatMode
import com.simplecityapps.playback.queue.ShuffleMode
import com.simplecityapps.shuttle.model.AlbumArtistGroupKey
import com.simplecityapps.shuttle.model.AlbumGroupKey
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.PlayContext
import com.simplecityapps.shuttle.model.Song
import io.kotest.matchers.shouldBe
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain

class RecordResumePointsTest {
    private val dispatcher = UnconfinedTestDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + dispatcher)
    private val playbackOperations = FakePlaybackOperations()
    private val queueOperations = FakeQueueOperations()
    private val playHistory = FakePlayHistoryRepository()
    private var now = Instant.parse("2026-10-01T08:00:00Z")

    private val recordResumePoints = RecordResumePoints(playbackOperations, queueOperations, playHistory, scope, dispatcher) { now }

    private val album = PlayContext.Album(AlbumGroupKey("album", AlbumArtistGroupKey("artist")))
    private val songs = (1L..4L).map { createSong(id = it, duration = 200_000, path = "/music/$it.flac") }

    private val otherAlbum = PlayContext.Album(AlbumGroupKey("other", AlbumArtistGroupKey("artist")))
    private val otherSongs = (11L..13L).map { createSong(id = it, duration = 200_000, path = "/music/$it.flac") }

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        queueOperations.playContext = album
    }

    @AfterTest
    fun tearDown() {
        scope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `a song saves its place in the queue once it plays not as it becomes current`() {
        recordResumePoints.start()

        setCurrent(2)
        playHistory.savedResumePoints shouldBe emptyList()

        playTo(1_000, step = 1_000)
        playHistory.resumePoints[album] shouldBe point(track = 2, positionMs = 1_000)
    }

    @Test
    fun `while it plays the position is saved every ten seconds a seek within two seconds and a pause straight away`() {
        recordResumePoints.start()
        setCurrent(0)

        playTo(8_000, step = 1_000)
        playHistory.resumePoints[album]?.positionMs shouldBe 1_000

        now += 10.seconds
        playTo(9_000, from = 9_000)
        playHistory.resumePoints[album]?.positionMs shouldBe 9_000

        playbackOperations.progressFlow.value = PlaybackProgress(120_000, 200_000)
        playbackOperations.progressFlow.value = PlaybackProgress(150_000, 200_000)
        playHistory.resumePoints[album]?.positionMs shouldBe 9_000
        dispatcher.scheduler.advanceUntilIdle()
        playHistory.resumePoints[album]?.positionMs shouldBe 150_000
        playHistory.savedResumePoints.map { it.positionMs } shouldBe listOf(1_000L, 9_000L, 150_000L)

        playbackOperations.pausePositionFlow.tryEmit(SongPosition(songs[0], 151_500))
        playHistory.resumePoints[album] shouldBe point(track = 0, positionMs = 151_500)
    }

    @Test
    fun `the shuffle mode is saved with the point`() {
        recordResumePoints.start()

        setCurrent(1, shuffleMode = ShuffleMode.On)
        playTo(1_000, step = 1_000)

        playHistory.resumePoints[album]?.shuffled shouldBe true
    }

    @Test
    fun `the last song playing through marks the context finished until it plays again`() {
        recordResumePoints.start()
        setCurrent(3)
        playTo(190_000, from = 180_000)

        playbackOperations.trackEndedFlow.tryEmit(TrackEnd(songs[3].id * 100 + 3, songs[3]))
        playHistory.resumePoints[album]?.finished shouldBe true

        playTo(1_000, step = 1_000)
        dispatcher.scheduler.advanceUntilIdle()
        playHistory.resumePoints[album]?.finished shouldBe false
    }

    @Test
    fun `replaying a finished context's last song and leaving partway makes its point one to resume`() {
        finishLastSong()

        // Both players go back to the start before they report playing.
        playbackOperations.progressFlow.value = PlaybackProgress(0, 200_000)
        playbackOperations.playbackStateFlow.value = PlaybackState.Loading
        playTo(2_000, step = 1_000)
        playbackOperations.playbackStateFlow.value = PlaybackState.Paused
        playbackOperations.pausePositionFlow.tryEmit(SongPosition(songs[3], 2_500))

        playHistory.resumePoints[album] shouldBe point(track = 3, positionMs = 2_500)
    }

    @Test
    fun `a replayed last song is no longer finished as soon as it plays on`() {
        finishLastSong()

        playbackOperations.progressFlow.value = PlaybackProgress(0, 200_000)
        playTo(1_000, step = 1_000)
        dispatcher.scheduler.advanceUntilIdle()

        playHistory.resumePoints[album] shouldBe point(track = 3, positionMs = 1_000)
    }

    @Test
    fun `a late progress update after the last song ends leaves the context finished`() {
        recordResumePoints.start()
        setCurrent(3)
        playTo(190_000, from = 180_000)
        playbackOperations.trackEndedFlow.tryEmit(TrackEnd(songs[3].id * 100 + 3, songs[3]))

        playbackOperations.progressFlow.value = PlaybackProgress(200_000, 200_000)
        playbackOperations.pausePositionFlow.tryEmit(SongPosition(songs[3], 200_000))
        dispatcher.scheduler.advanceUntilIdle()

        playHistory.resumePoints[album]?.finished shouldBe true
    }

    @Test
    fun `going back to the start of a finished song without playing leaves the context finished`() {
        finishLastSong()

        playbackOperations.progressFlow.value = PlaybackProgress(0, 200_000)
        dispatcher.scheduler.advanceUntilIdle()

        playHistory.resumePoints[album]?.finished shouldBe true
    }

    @Test
    fun `replaying a finished song and pausing before it plays on leaves the context finished`() {
        finishLastSong()

        playbackOperations.progressFlow.value = PlaybackProgress(0, 200_000)
        playbackOperations.playbackStateFlow.value = PlaybackState.Playing
        playbackOperations.playbackStateFlow.value = PlaybackState.Paused
        playbackOperations.pausePositionFlow.tryEmit(SongPosition(songs[3], 0))
        dispatcher.scheduler.advanceUntilIdle()

        playHistory.resumePoints[album]?.finished shouldBe true
    }

    @Test
    fun `a song playing through into the next leaves the next song at its start if paused before it ticks`() {
        recordResumePoints.start()
        setCurrent(1)
        playTo(190_000, from = 180_000)

        playbackOperations.trackEndedFlow.tryEmit(TrackEnd(songs[1].id * 100 + 1, songs[1]))
        setCurrent(2)
        playbackOperations.playbackStateFlow.value = PlaybackState.Paused

        playHistory.resumePoints[album] shouldBe point(track = 2, positionMs = 0)
    }

    @Test
    fun `a song repeated then left for another album leaves the old album's point where it got to`() {
        recordResumePoints.start()
        setCurrent(1)
        playThroughOnRepeatOne(1)

        queueOperations.playContext = otherAlbum
        setCurrent(0, queue = otherSongs)
        playbackOperations.playbackStateFlow.value = PlaybackState.Paused
        dispatcher.scheduler.advanceUntilIdle()

        playHistory.resumePoints[album] shouldBe point(track = 1, positionMs = 30_000)
        playHistory.resumePoints[otherAlbum] shouldBe null
    }

    @Test
    fun `a song repeated then skipped keeps its point until the next song plays`() {
        recordResumePoints.start()
        setCurrent(1)
        playThroughOnRepeatOne(1)

        setCurrent(2)
        playbackOperations.playbackStateFlow.value = PlaybackState.Paused
        dispatcher.scheduler.advanceUntilIdle()

        playHistory.resumePoints[album] shouldBe point(track = 1, positionMs = 30_000)
    }

    @Test
    fun `a finished context restored at launch stays finished`() {
        val finished = point(track = 3, positionMs = 200_000).copy(finished = true)
        playHistory.resumePoints[album] = finished
        recordResumePoints.start()

        setCurrent(3)
        playbackOperations.progressFlow.value = PlaybackProgress(200_000, 200_000)
        dispatcher.scheduler.advanceUntilIdle()

        playHistory.savedResumePoints shouldBe emptyList()
        playHistory.resumePoints[album] shouldBe finished
    }

    @Test
    fun `a song ending mid queue or on repeat doesn't finish the context`() {
        recordResumePoints.start()
        setCurrent(1)
        playTo(10_000)
        playbackOperations.trackEndedFlow.tryEmit(TrackEnd(songs[1].id * 100 + 1, songs[1]))
        playHistory.resumePoints[album]?.finished shouldBe false

        setCurrent(3)
        playTo(10_000)
        queueOperations.repeatModeFlow.value = RepeatMode.All
        playbackOperations.trackEndedFlow.tryEmit(TrackEnd(songs[3].id * 100 + 3, songs[3]))
        dispatcher.scheduler.advanceUntilIdle()
        playHistory.resumePoints[album]?.finished shouldBe false
    }

    @Test
    fun `a new context mid play leaves the old one where it got to and takes the new one's place`() {
        recordResumePoints.start()
        setCurrent(1)
        playTo(30_000)

        queueOperations.playContext = otherAlbum
        setCurrent(0, queue = otherSongs)
        playTo(5_000, step = 1_000)
        dispatcher.scheduler.advanceUntilIdle()

        playHistory.resumePoints[album] shouldBe point(track = 1, positionMs = 30_000)
        playHistory.resumePoints[otherAlbum] shouldBe point(track = 0, positionMs = 1_000, context = otherAlbum, queue = otherSongs)
    }

    @Test
    fun `a failed write doesn't stop the ones after it`() {
        recordResumePoints.start()
        setCurrent(0)
        playHistory.failResumePointSaves = true
        playTo(10_000)
        playHistory.savedResumePoints shouldBe emptyList()

        playHistory.failResumePointSaves = false
        playbackOperations.pausePositionFlow.tryEmit(SongPosition(songs[0], 12_000))

        playHistory.resumePoints[album] shouldBe point(track = 0, positionMs = 12_000)
    }

    @Test
    fun `resuming a context leaves its point alone until the song plays on from the seek`() {
        val stored = point(track = 2, positionMs = 45_000)
        playHistory.resumePoints[album] = stored
        queueOperations.playContext = otherAlbum
        recordResumePoints.start()
        setCurrent(0, queue = otherSongs)
        playTo(20_000)

        // The resume queues the context while the old queue plays, then its load pauses and seeks.
        queueOperations.playContext = album
        setCurrent(2)
        playbackOperations.progressFlow.value = PlaybackProgress(0, 200_000)
        playbackOperations.pausePositionFlow.tryEmit(SongPosition(songs[2], 0))
        dispatcher.scheduler.advanceUntilIdle()
        playHistory.resumePoints[album] shouldBe stored

        playTo(46_000, from = 45_000, step = 1_000)
        dispatcher.scheduler.advanceUntilIdle()
        playHistory.resumePoints[album] shouldBe point(track = 2, positionMs = 46_000)
    }

    @Test
    fun `a queue without a context saves nothing`() {
        queueOperations.playContext = PlayContext.None
        recordResumePoints.start()

        setCurrent(0)
        playTo(30_000)

        playHistory.savedResumePoints shouldBe emptyList()
    }

    @Test
    fun `a song added outside the context never takes the point`() {
        recordResumePoints.start()
        setCurrent(1)
        playTo(30_000)

        // Play next adds a foreign song after song 1.
        setCurrent(2, queue = withAdded, added = setOf(2))
        playTo(5_000, step = 1_000)
        playbackOperations.pausePositionFlow.tryEmit(SongPosition(foreign, 5_000))
        dispatcher.scheduler.advanceUntilIdle()
        playHistory.resumePoints[album] shouldBe point(track = 1, positionMs = 30_000)
    }

    @Test
    fun `the point moves on to the next context song after an added one`() {
        recordResumePoints.start()
        setCurrent(1)
        playTo(30_000)

        setCurrent(2, queue = withAdded, added = setOf(2))
        playTo(190_000, from = 180_000)
        playbackOperations.trackEndedFlow.tryEmit(TrackEnd(foreign.id * 100 + 2, foreign))
        setCurrent(3, queue = withAdded, added = setOf(2))
        playTo(1_000, step = 1_000)
        dispatcher.scheduler.advanceUntilIdle()

        // Track counts context songs only: song 2 is index 2 among the unmarked items.
        playHistory.resumePoints[album] shouldBe point(track = 2, positionMs = 1_000).copy(trackCount = 4)
    }

    @Test
    fun `track and count ignore added songs`() {
        recordResumePoints.start()
        setCurrent(3, queue = withAdded, added = setOf(2))
        playTo(1_000, step = 1_000)

        playHistory.resumePoints[album] shouldBe point(track = 2, positionMs = 1_000).copy(trackCount = 4)
    }

    @Test
    fun `the last context song playing through finishes the context though added songs follow`() {
        recordResumePoints.start()
        setCurrent(3, queue = withAddedAtEnd, added = setOf(4))
        playTo(10_000)
        playbackOperations.trackEndedFlow.tryEmit(TrackEnd(songs[3].id * 100 + 3, songs[3]))
        playHistory.resumePoints[album]?.finished shouldBe true
    }

    @Test
    fun `an added song starting after the last context song leaves the context finished where it ended`() {
        recordResumePoints.start()
        setCurrent(3, queue = withAddedAtEnd, added = setOf(4))
        playTo(190_000, from = 180_000)
        playbackOperations.trackEndedFlow.tryEmit(TrackEnd(songs[3].id * 100 + 3, songs[3]))

        // Android publishes the added song's 0 before its queue moves on.
        playbackOperations.progressFlow.value = PlaybackProgress(0, 200_000)
        setCurrent(4, queue = withAddedAtEnd, added = setOf(4))
        playTo(5_000, step = 1_000)
        dispatcher.scheduler.advanceUntilIdle()

        playHistory.resumePoints[album] shouldBe point(track = 3, positionMs = 190_000).copy(trackCount = 4, finished = true)
    }

    @Test
    fun `seeking back into the last context song as it ends and playing on makes its point one to resume`() {
        recordResumePoints.start()
        setCurrent(3, queue = withAddedAtEnd, added = setOf(4))
        playTo(190_000, from = 180_000)
        playbackOperations.trackEndedFlow.tryEmit(TrackEnd(songs[3].id * 100 + 3, songs[3]))

        playTo(101_000, from = 100_000, step = 1_000)
        dispatcher.scheduler.advanceUntilIdle()

        playHistory.resumePoints[album] shouldBe point(track = 3, positionMs = 101_000).copy(trackCount = 4)
    }

    @Test
    fun `pausing in an added song after a context song played through leaves the point at the next context song's start`() {
        recordResumePoints.start()
        setCurrent(1)
        playTo(190_000, from = 180_000)
        playbackOperations.trackEndedFlow.tryEmit(TrackEnd(songs[1].id * 100 + 1, songs[1]))

        setCurrent(2, queue = withAdded, added = setOf(2))
        playTo(5_000, step = 1_000)
        playbackOperations.pausePositionFlow.tryEmit(SongPosition(foreign, 5_000))
        dispatcher.scheduler.advanceUntilIdle()

        playHistory.resumePoints[album] shouldBe point(track = 2, positionMs = 0).copy(trackCount = 4)
    }

    @Test
    fun `pausing in an added song straight after the context song played through leaves the point at the next context song's start`() {
        recordResumePoints.start()
        setCurrent(1)
        playTo(190_000, from = 180_000)
        playbackOperations.trackEndedFlow.tryEmit(TrackEnd(songs[1].id * 100 + 1, songs[1]))

        setCurrent(2, queue = withAdded, added = setOf(2))
        playbackOperations.playbackStateFlow.value = PlaybackState.Paused
        dispatcher.scheduler.advanceUntilIdle()

        playHistory.resumePoints[album] shouldBe point(track = 2, positionMs = 0).copy(trackCount = 4)
    }

    @Test
    fun `with shuffle on the track is the song's place in the shuffled order`() {
        recordResumePoints.start()
        setCurrent(1, shuffleMode = ShuffleMode.On, queue = shuffled)
        playTo(1_000, step = 1_000)

        playHistory.resumePoints[album] shouldBe point(track = 1, positionMs = 1_000, queue = shuffled).copy(shuffled = true)
    }

    @Test
    fun `with shuffle on only the last song in the shuffled order finishes the context`() {
        recordResumePoints.start()
        setCurrent(1, shuffleMode = ShuffleMode.On, queue = shuffled)
        playTo(10_000)
        playbackOperations.trackEndedFlow.tryEmit(TrackEnd(shuffled[1].id * 100 + 1, shuffled[1]))
        playHistory.resumePoints[album]?.finished shouldBe false

        setCurrent(3, shuffleMode = ShuffleMode.On, queue = shuffled)
        playTo(10_000)
        playbackOperations.trackEndedFlow.tryEmit(TrackEnd(shuffled[3].id * 100 + 3, shuffled[3]))
        playHistory.resumePoints[album]?.finished shouldBe true
    }

    @Test
    fun `a playing song that stops being added outside the context starts recording`() {
        recordResumePoints.start()
        setCurrent(2, queue = withAdded, added = setOf(2))
        playTo(5_000, step = 1_000)
        playHistory.savedResumePoints shouldBe emptyList()

        // Same song and uid, now unmarked by a same-songs setQueue.
        setCurrent(2, queue = withAdded)
        playTo(7_000, from = 6_000, step = 1_000)
        dispatcher.scheduler.advanceUntilIdle()

        playHistory.resumePoints[album] shouldBe point(track = 2, positionMs = 6_000, queue = withAdded)
    }

    @Test
    fun `on repeat all the last context song followed only by added songs hands the point to the first song`() {
        recordResumePoints.start()
        queueOperations.repeatModeFlow.value = RepeatMode.All
        setCurrent(3, queue = withAddedAtEnd, added = setOf(4))
        playTo(190_000, from = 180_000)
        playbackOperations.trackEndedFlow.tryEmit(TrackEnd(songs[3].id * 100 + 3, songs[3]))

        setCurrent(4, queue = withAddedAtEnd, added = setOf(4))
        playbackOperations.playbackStateFlow.value = PlaybackState.Paused
        dispatcher.scheduler.advanceUntilIdle()

        playHistory.resumePoints[album] shouldBe point(track = 0, positionMs = 0).copy(trackCount = 4)
    }

    private val shuffled = listOf(songs[2], songs[0], songs[3], songs[1])

    private val foreign = createSong(id = 99, duration = 200_000, path = "/music/99.flac")
    private val withAdded = songs.take(2) + foreign + songs.drop(2)
    private val withAddedAtEnd = songs + foreign

    private fun setCurrent(
        index: Int,
        shuffleMode: ShuffleMode = ShuffleMode.Off,
        queue: List<Song> = songs,
        added: Set<Int> = emptySet()
    ) {
        val items = queue.mapIndexed { i, song -> QueueItem(uid = song.id * 100 + i, song = song, isCurrent = i == index, addedOutsideContext = i in added) }
        queueOperations.queueStateFlow.value = QueueState(items = items, currentItem = items[index], currentPosition = index, shuffleMode = shuffleMode)
    }

    /** The context's last song plays to its end, where both players pause. */
    private fun finishLastSong() {
        recordResumePoints.start()
        setCurrent(3)
        playTo(190_000, from = 180_000)
        playbackOperations.trackEndedFlow.tryEmit(TrackEnd(songs[3].id * 100 + 3, songs[3]))
        playbackOperations.playbackStateFlow.value = PlaybackState.Paused
        playbackOperations.pausePositionFlow.tryEmit(SongPosition(songs[3], 200_000))
    }

    /** The current song plays to its end and, on repeat one, from its start again to 30 s. */
    private fun playThroughOnRepeatOne(index: Int) {
        queueOperations.repeatModeFlow.value = RepeatMode.One
        playTo(190_000, from = 180_000)
        playbackOperations.trackEndedFlow.tryEmit(TrackEnd(songs[index].id * 100 + index, songs[index]))
        playTo(30_000)
        dispatcher.scheduler.advanceUntilIdle()
    }

    private fun playTo(
        to: Int,
        from: Int = 0,
        step: Int = 10_000
    ) {
        playbackOperations.playbackStateFlow.value = PlaybackState.Playing
        (from..to step step).forEach { position -> playbackOperations.progressFlow.value = PlaybackProgress(position, 200_000) }
    }

    private fun point(
        track: Int,
        positionMs: Long,
        context: PlayContext = album,
        queue: List<Song> = songs
    ) = ResumePoint(context, MediaProviderType.Shuttle, queue[track].path, positionMs, track, queue.size, shuffled = false, finished = false, updatedAt = now)
}
