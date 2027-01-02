package com.simplecityapps.playback.spec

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

    @After
    fun tearDown() {
        harness.release()
    }

    private fun queued() = queue.queueStateFlow.value.items.map { it.song.id }

    private fun current() = queue.queueStateFlow.value.currentItem?.song?.id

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
        queue.getQueue(ShuffleMode.Off).map { it.song.id } shouldBe listOf(1L, 2L, 3L)
    }

    @Test
    fun `a long queue that shuffle is kept for keeps the chosen song and the list order`() {
        harness.run {
            queue.setShuffleMode(ShuffleMode.On, reshuffle = false)
            queue.setQueue(songs, position = 4)
        }

        val inListOrder = queue.getQueue(ShuffleMode.Off).map { it.song.id }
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
    fun `adding next takes only the first songs that fit, with shuffle on`() {
        harness.run {
            queue.setShuffleMode(ShuffleMode.On, reshuffle = false)
            queue.setQueue(songs.take(2), songs.take(2))
        }

        val addition = harness.run { queue.addToNext(songs.drop(2)) }

        addition shouldBe QueueAddition(added = 1)
        queued() shouldBe listOf(1L, 3L, 2L)
    }

    @Test
    fun `a full queue takes nothing at either end`() {
        harness.run { queue.setQueue(songs.take(3)) }

        harness.run { queue.addToQueue(songs.drop(3)) } shouldBe QueueAddition(added = 0)
        harness.run { queue.addToNext(songs.drop(3)) } shouldBe QueueAddition(added = 0)

        queued() shouldBe listOf(1L, 2L, 3L)
    }

    @Test
    fun `adding to an empty queue fills it up to the limit`() {
        val addition = harness.run { queue.addToQueue(songs) }

        addition shouldBe QueueAddition(added = 3, setAsNewQueue = true)
        queued() shouldBe listOf(1L, 2L, 3L)
    }
}
