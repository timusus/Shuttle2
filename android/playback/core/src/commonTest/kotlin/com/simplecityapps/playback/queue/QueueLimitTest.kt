package com.simplecityapps.playback.queue

import com.simplecityapps.shuttle.model.Song
import io.kotest.matchers.collections.shouldBeSorted
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import kotlin.random.Random
import kotlin.test.Test

class QueueLimitTest {
    private val library = (1L..8L).map { song(it) }

    private fun List<Song>.ids() = map { it.id }

    private fun songs(vararg ids: Long) = ids.map { song(it) }

    @Test
    fun `an unshuffled queue starts at the chosen song`() {
        val trimmed = trimQueue(library, null, position = 2, shuffled = false, max = 3)

        trimmed.songs.ids() shouldBe listOf(3L, 4L, 5L)
        trimmed.position shouldBe 0
    }

    @Test
    fun `a chosen song near the end is kept with the songs before it`() {
        val trimmed = trimQueue(library, null, position = 6, shuffled = false, max = 3)

        trimmed.songs.ids() shouldBe listOf(6L, 7L, 8L)
        trimmed.position shouldBe 1
    }

    @Test
    fun `a shuffled order is cut from the chosen song and the queue order holds the same songs`() {
        val shuffled = songs(8, 3, 6, 1, 5, 2, 7, 4)

        val trimmed = trimQueue(library, shuffled, position = 2, shuffled = true, max = 3)

        trimmed.shuffleSongs?.ids() shouldBe listOf(6L, 1L, 5L)
        trimmed.songs.ids() shouldBe listOf(1L, 5L, 6L)
        trimmed.position shouldBe 0
    }

    @Test
    fun `with shuffle off a shuffled order is cut to the songs of the run`() {
        val shuffled = songs(8, 3, 6, 1, 5, 2, 7, 4)

        val trimmed = trimQueue(library, shuffled, position = 0, shuffled = false, max = 3)

        trimmed.songs.ids() shouldBe listOf(1L, 2L, 3L)
        trimmed.shuffleSongs?.ids() shouldBe listOf(3L, 1L, 2L)
    }

    @Test
    fun `a repeated song is cut copy by copy`() {
        val queue = songs(1, 2, 1, 3, 1, 4)
        val shuffled = songs(4, 1, 3, 1, 2, 1)

        val trimmed = trimQueue(queue, shuffled, position = 1, shuffled = true, max = 3)

        trimmed.shuffleSongs?.ids() shouldBe listOf(1L, 3L, 1L)
        trimmed.songs.ids() shouldBe listOf(1L, 1L, 3L)
    }

    @Test
    fun `a retained shuffle picks songs from the whole list with the chosen one in list order`() {
        repeat(20) { seed ->
            val trimmed = trimQueue(library, null, position = 7, shuffled = true, max = 3, random = Random(seed))

            trimmed.songs shouldHaveSize 3
            trimmed.songs.ids().shouldBeSorted()
            trimmed.songs.ids() shouldContain 8L
            trimmed.songs[trimmed.position].id shouldBe 8L
        }
        (0..20).flatMap { trimQueue(library, null, 7, shuffled = true, max = 3, random = Random(it)).songs.ids() }.toSet() shouldBe library.ids().toSet()
    }

    @Test
    fun `a queue exactly at the maximum is left alone`() {
        val trimmed = trimQueue(library, null, position = 5, shuffled = true, max = 8)

        trimmed.songs shouldBe library
        trimmed.position shouldBe 5
    }

    @Test
    fun `a position outside the queue stays outside the cut one`() {
        val trimmed = trimQueue(library, null, position = 8, shuffled = false, max = 3)

        (trimmed.position in trimmed.songs.indices) shouldBe false
    }
}
