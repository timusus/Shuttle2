package com.simplecityapps.playback.queue

import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.test.utils.TestExoPlayerBuilder
import com.simplecityapps.playback.engine.SongUriResolver
import com.simplecityapps.playback.exoplayer.MediaResolver
import com.simplecityapps.playback.exoplayer.ResolvedMedia
import com.simplecityapps.playback.fakes.RecordingFatalErrors
import com.simplecityapps.playback.settings.PlaybackSettings
import com.simplecityapps.playback.spec.PlaybackHarness.Companion.song
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import com.simplecityapps.shuttle.settings.SettingsStore
import io.kotest.matchers.ints.shouldBeLessThanOrEqual
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** A song data refresh replaces a player item only when the item would differ. */
// Robolectric: drives a real TestExoPlayerBuilder-backed ExoPlayer, to observe its timeline changes.
@RunWith(RobolectricTestRunner::class)
class QueueRefreshTest {
    private val player: ExoPlayer = TestExoPlayerBuilder(RuntimeEnvironment.getApplication()).build()

    private val queue =
        QueueFacade(
            player,
            PlaybackSettings(SettingsStore(InMemoryKeyValueStore())),
            SongUriResolver(MediaResolver { song, _ -> ResolvedMedia(uri = song.path, mimeType = song.mimeType, isRemote = false) }, Dispatchers.IO),
            buildContext = Dispatchers.Unconfined,
            mainImmediateDispatcher = Dispatchers.Main.immediate,
            fatalErrors = RecordingFatalErrors()
        )

    private val songs = (1L..4L).map { song(it) }

    private var timelineChanges = 0

    @Before
    fun setUp() {
        setQueue(songs, ShuffleMode.On)
        player.addListener(
            object : Player.Listener {
                override fun onTimelineChanged(
                    timeline: Timeline,
                    reason: Int
                ) {
                    timelineChanges++
                }
            }
        )
    }

    @After
    fun tearDown() {
        player.release()
    }

    private fun setQueue(
        songs: List<Song>,
        shuffleMode: ShuffleMode
    ) = runBlocking {
        val newQueue = queue.buildQueue(songs, listOf(songs[2], songs[0], songs[3], songs[1]).take(songs.size), 0)
        queue.setQueueIfContentVersion(queue.queueStateFlow.value.contentVersion, newQueue, shuffleMode)
    }

    /** A long queue, shuffled so that the song playing next sits among later songs, away from the current one. */
    private fun setLongQueue(): List<Song> {
        val long = (1L..300L).map { song(it) }
        runBlocking {
            val newQueue = queue.buildQueue(long, listOf(long[150], long[171]) + (long - long[150] - long[171]), 0)
            queue.setQueueIfContentVersion(queue.queueStateFlow.value.contentVersion, newQueue, ShuffleMode.On)
        }
        player.currentMediaItemIndex shouldBe 150
        player.nextMediaItemIndex shouldBe 171
        timelineChanges = 0
        return long
    }

    private fun moved(song: Song) = song.copy(path = "/music/moved/${song.id}.mp3")

    /** Identifies the source the player holds at [index]: a replaced source gets a new one, even for an equal item. */
    private fun sourceUid(index: Int) = player.currentTimeline.getUidOfPeriod(index)

    private fun items() = (0 until player.mediaItemCount).map { player.getMediaItemAt(it) }

    private fun published(songId: Long) = queue.queueStateFlow.value.items.single { it.song.id == songId }.song

    private fun title(index: Int) = player.getMediaItemAt(index).mediaMetadata.title.toString()

    @Test
    fun `a play count refresh publishes the song without a new timeline`() {
        val timeline = player.currentTimeline

        queue.updateSongs(listOf(songs[1].copy(playCount = 7)))

        published(2).playCount shouldBe 7
        // Equal items fire no event, so only the instance shows whether the player built another.
        (player.currentTimeline === timeline) shouldBe true
        timelineChanges shouldBe 0
    }

    @Test
    fun `a mixed refresh replaces only the item that differs and publishes both songs`() {
        val untouched = player.getMediaItemAt(1)

        queue.updateSongs(listOf(songs[1].copy(playCount = 7), songs[2].copy(name = "renamed")))

        (player.getMediaItemAt(1) === untouched) shouldBe true
        title(2) shouldBe "renamed"
        published(2).playCount shouldBe 7
        published(3).name shouldBe "renamed"
        timelineChanges shouldBe 1
    }

    @Test
    fun `a changed title or stream replaces the item and keeps its uid and place`() {
        val uids = queue.queueStateFlow.value.items.map { it.uid }
        val shuffled = player.shuffledIndices()
        val current = player.currentMediaItemIndex

        queue.updateSongs(listOf(songs[1].copy(name = "renamed"), songs[3].copy(path = "/music/moved.mp3")))

        title(1) shouldBe "renamed"
        player.getMediaItemAt(3).localConfiguration?.uri?.path shouldBe "/music/moved.mp3"
        queue.queueStateFlow.value.items.map { it.uid } shouldBe uids
        player.shuffledIndices() shouldBe shuffled
        player.currentMediaItemIndex shouldBe current
    }

    @Test
    fun `a new stream for every song of a long queue takes a few timeline changes`() {
        val long = setLongQueue()

        queue.updateSongs(long.map(::moved))

        items().map { it.localConfiguration?.uri?.path } shouldBe long.map { moved(it).path }
        timelineChanges shouldBeLessThanOrEqual 6
    }

    @Test
    fun `a new stream for every other song takes a few timeline changes and leaves the rest as they were`() {
        val long = setLongQueue()
        val before = items()
        val uids = before.map { it.queueUid }
        val shuffled = player.shuffledIndices()
        val nextSource = sourceUid(171)
        player.seekTo(30_000)
        // The odd places keep their streams: the next song is one, and one more is renamed where it is.
        val updates = long.filterIndexed { index, _ -> index % 2 == 0 }.map(::moved) + long[21].copy(name = "renamed")

        queue.updateSongs(updates)

        timelineChanges shouldBeLessThanOrEqual 8
        items().map { it.queueUid } shouldBe uids
        player.shuffledIndices() shouldBe shuffled
        player.currentMediaItemIndex shouldBe 150
        player.currentPosition shouldBe 30_000L
        sourceUid(171) shouldBe nextSource
        title(21) shouldBe "renamed"
        (0 until 300 step 2).map { player.getMediaItemAt(it).localConfiguration?.uri?.path } shouldBe
            (0 until 300 step 2).map { moved(long[it]).path }
        (1 until 300 step 2).filter { it != 21 }.all { player.getMediaItemAt(it) === before[it] } shouldBe true
    }

    @Test
    fun `changed replay gain reaches the current and next entries`() {
        val current = player.currentMediaItemIndex
        val next = player.nextMediaItemIndex

        queue.updateSongs(listOf(current, next).map { index -> songs[index].copy(replayGainTrack = -3.5) })

        listOf(current, next).map { index -> player.getMediaItemAt(index).queueEntry.replayGain.trackGain } shouldBe listOf(-3.5, -3.5)
        timelineChanges shouldBe 0
    }

    @Test
    fun `setting the same songs still clears marks`() = runTest {
        queue.addToQueue(listOf(song(5)))
        val all = queue.queueStateFlow.value.items.map { it.song }.sortedBy { it.id }
        queue.queueStateFlow.value.items.count { it.addedOutsideContext } shouldBe 1

        queue.setQueue(all, null, 0)

        queue.queueStateFlow.value.items.count { it.addedOutsideContext } shouldBe 0
        (0 until player.mediaItemCount).count { player.getMediaItemAt(it).queueEntry.addedOutsideContext } shouldBe 0
    }
}
