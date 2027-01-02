package com.simplecityapps.playback.spec

import com.simplecityapps.playback.PlaybackState
import com.simplecityapps.playback.chromecast.FakeSongRepository
import com.simplecityapps.playback.queue.QueueAddition
import com.simplecityapps.playback.queue.ShuffleMode
import com.simplecityapps.playback.spec.PlaybackHarness.Companion.song
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.shouldBe
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A queue of at most three songs, driven through [com.simplecityapps.playback.queue.QueueOperations] on the real player. */
@RunWith(RobolectricTestRunner::class)
class QueueLimitSpecTest {
    private val songs = (1L..6L).map { id -> song(id) }
    private val harness = PlaybackHarness(songRepository = FakeSongRepository(songs), maxQueueSize = 3)
    private val queue = harness.queueOperations
    private val playback = harness.playbackOperations

    @After
    fun tearDown() {
        harness.release()
    }

    private fun queued() = queue.queueStateFlow.value.items.map { it.song.id }

    private fun unshuffled() = queue.getQueue(ShuffleMode.Off).map { it.song.id }

    private fun current() = queue.queueStateFlow.value.currentItem?.song?.id

    /** A full queue presented as [presented], paused part way into the song at [position]. */
    private fun fullQueue(
        position: Int,
        presented: List<Long> = listOf(1L, 2L, 3L),
        shuffled: Boolean = false
    ) {
        harness.run {
            if (shuffled) {
                queue.setShuffleMode(ShuffleMode.On, reshuffle = false)
                queue.setQueue(songs.take(3), presented.map { id -> songs[id.toInt() - 1] }, position)
            } else {
                queue.setQueue(songs.take(3), position = position)
            }
        }
        var loaded: Result<Boolean>? = null
        playback.load(POSITION_MS) { loaded = it }
        harness.runUntil { loaded != null && playback.playbackStateFlow.value == PlaybackState.Paused }
    }

    /** Plays [ids] next and checks the current item was left where it was. */
    private fun playNext(vararg ids: Long): QueueAddition {
        val uid = queue.queueStateFlow.value.currentItem?.uid
        val addition = harness.run { queue.addToNext(ids.map { id -> songs[id.toInt() - 1] }) }
        queue.queueStateFlow.value.currentItem?.uid shouldBe uid
        playback.getProgress() shouldBe POSITION_MS
        playback.playbackStateFlow.value shouldBe PlaybackState.Paused
        return addition
    }

    @Test
    fun `a long queue is cut to the songs from the chosen one`() {
        harness.run { queue.setQueue(songs, position = 1) }

        queued() shouldBe listOf(2L, 3L, 4L)
        current() shouldBe 2
    }

    @Test
    fun `a long shuffled queue is cut to the songs presented from the chosen one`() {
        harness.run {
            queue.setShuffleMode(ShuffleMode.On, reshuffle = false)
            queue.setQueue(songs, songs.reversed(), position = 4)
        }

        queued() shouldBe listOf(3L, 2L, 1L)
        current() shouldBe 2
        unshuffled() shouldBe listOf(1L, 2L, 3L)
    }

    @Test
    fun `a long queue that shuffle is kept for keeps the chosen song and the list order`() {
        harness.run {
            queue.setShuffleMode(ShuffleMode.On, reshuffle = false)
            queue.setQueue(songs, position = 4)
        }

        val inListOrder = unshuffled()
        inListOrder.size shouldBe 3
        inListOrder shouldBe inListOrder.sorted()
        inListOrder shouldContain 5L
        current() shouldBe 5
    }

    @Test
    fun `adding to the end takes only the first songs that fit`() {
        harness.run { queue.setQueue(songs.take(2)) }

        val addition = harness.run { queue.addToQueue(songs.drop(2)) }

        addition shouldBe QueueAddition(added = 1)
        queued() shouldBe listOf(1L, 2L, 3L)
    }

    @Test
    fun `a full queue takes nothing at its end`() {
        harness.run { queue.setQueue(songs.take(3)) }

        harness.run { queue.addToQueue(songs.drop(3)) } shouldBe QueueAddition(added = 0)

        queued() shouldBe listOf(1L, 2L, 3L)
    }

    @Test
    fun `playing next on a full queue drops the last song`() {
        fullQueue(position = 0)

        playNext(4) shouldBe QueueAddition(added = 1)

        queued() shouldBe listOf(1L, 4L, 2L)
    }

    @Test
    fun `playing next from the middle of a full queue drops the last song`() {
        fullQueue(position = 1)

        playNext(4) shouldBe QueueAddition(added = 1)

        queued() shouldBe listOf(1L, 2L, 4L)
    }

    @Test
    fun `playing next from the end of a full queue drops the first song`() {
        fullQueue(position = 2)

        playNext(4) shouldBe QueueAddition(added = 1)

        queued() shouldBe listOf(2L, 3L, 4L)
    }

    @Test
    fun `playing next more songs than follow the current one drops from the start too`() {
        fullQueue(position = 1)

        playNext(4, 5) shouldBe QueueAddition(added = 2)

        queued() shouldBe listOf(2L, 4L, 5L)
    }

    @Test
    fun `playing next more songs than the queue holds keeps the current one`() {
        fullQueue(position = 2)

        playNext(4, 5, 6, 1) shouldBe QueueAddition(added = 2)

        queued() shouldBe listOf(3L, 4L, 5L)
    }

    @Test
    fun `playing next on a full shuffled queue drops the last song presented`() {
        fullQueue(position = 1, presented = listOf(3L, 1L, 2L), shuffled = true)

        playNext(4) shouldBe QueueAddition(added = 1)

        queued() shouldBe listOf(3L, 1L, 4L)
        unshuffled() shouldBe listOf(1L, 4L, 3L)
    }

    @Test
    fun `playing next from the end of a full shuffled queue drops the first song presented`() {
        fullQueue(position = 2, presented = listOf(3L, 1L, 2L), shuffled = true)

        playNext(4) shouldBe QueueAddition(added = 1)

        queued() shouldBe listOf(1L, 2L, 4L)
        unshuffled() shouldBe listOf(1L, 2L, 4L)
    }

    @Test
    fun `playing next several songs on a full shuffled queue keeps both orders`() {
        fullQueue(position = 0, presented = listOf(3L, 1L, 2L), shuffled = true)

        playNext(4, 5) shouldBe QueueAddition(added = 2)

        queued() shouldBe listOf(3L, 4L, 5L)
        unshuffled() shouldBe listOf(3L, 4L, 5L)
    }

    @Test
    fun `adding to an empty queue fills it up to the limit`() {
        val addition = harness.run { queue.addToQueue(songs) }

        addition shouldBe QueueAddition(added = 3, setAsNewQueue = true)
        queued() shouldBe listOf(1L, 2L, 3L)
    }

    private companion object {
        const val POSITION_MS = 500
    }
}
