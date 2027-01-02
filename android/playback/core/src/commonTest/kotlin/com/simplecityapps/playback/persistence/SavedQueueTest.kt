package com.simplecityapps.playback.persistence

import com.simplecityapps.playback.queue.ShuffleMode
import com.simplecityapps.playback.queue.song
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import kotlin.test.Test
import kotlinx.coroutines.test.runTest

/** The saved queue's format and rules, which Android's `QueueStore` and iOS's `IosPlaybackStore` both save and restore by. */
class SavedQueueTest {
    private val manager = PlaybackPreferenceManager(InMemoryKeyValueStore())
    private val writer = SavedQueueWriter(manager)

    private val a = song(1)
    private val b = song(2)
    private val c = song(3)

    /** A file opened from another app: not in the library. */
    private val opened = song(-7)

    private fun lookUp(vararg songs: Song): suspend (List<Long>) -> Map<Long, Song> = { ids -> songs.filter { it.id in ids }.associateBy { it.id } }

    @Test
    fun `the queue is saved in both orders as comma separated ids leaving out songs not in the library`() {
        writer.saveQueue(listOf(a, opened, b, c), listOf(c, a, opened, b))

        manager.queueIds shouldBe "1,2,3"
        manager.shuffleQueueIds shouldBe "3,1,2"
    }

    @Test
    fun `a queue of songs not in the library saves no queue`() {
        writer.saveQueue(listOf(opened), listOf(opened))

        manager.queueIds.shouldBeNull()
        manager.shuffleQueueIds.shouldBeNull()
    }

    @Test
    fun `the position is saved among the library songs with the song it names`() {
        writer.savePosition(listOf(opened, a, b), 2)

        manager.queuePosition shouldBe 1
        manager.restoreQueuePositionFromStart shouldBe false
        manager.nowPlaying?.songId shouldBe b.id
    }

    @Test
    fun `a current song not in the library saves the song after it to start from the beginning`() {
        writer.savePosition(listOf(a, opened, b), 1)

        manager.queuePosition shouldBe 1
        manager.restoreQueuePositionFromStart shouldBe true
        manager.nowPlaying?.songId shouldBe b.id
    }

    @Test
    fun `no position saves none`() {
        writer.savePosition(listOf(a, b), 0)
        writer.savePosition(emptyList(), null)

        manager.queuePosition.shouldBeNull()
        manager.nowPlaying.shouldBeNull()
    }

    @Test
    fun `the saved queue reads back in both orders at its position`() = runTest {
        writer.saveQueue(listOf(a, b, c), listOf(c, a, b))

        val saved = manager.readSavedQueue(ShuffleMode.On, 1, songsById = lookUp(a, b, c)).shouldNotBeNull()

        saved.songs shouldBe listOf(a, b, c)
        saved.shuffleSongs shouldBe listOf(c, a, b)
        saved.position shouldBe 1
        saved.fromStart shouldBe false
    }

    @Test
    fun `songs gone from the library are dropped and a gone current song restores the one after it from the start`() = runTest {
        writer.saveQueue(listOf(a, b, c), listOf(a, b, c))

        val saved = manager.readSavedQueue(ShuffleMode.Off, 1, songsById = lookUp(a, c)).shouldNotBeNull()

        saved.songs shouldBe listOf(a, c)
        saved.position shouldBe 1
        saved.fromStart shouldBe true
    }

    @Test
    fun `a queue saved by 1_0_10 restores the songs still in the library and skips removed ids and entries that are not ids`() = runTest {
        manager.queueIds = "1,99,x,2,,3"
        manager.shuffleQueueIds = "3,2,oops,1"

        val saved = manager.readSavedQueue(ShuffleMode.Off, 0, songsById = lookUp(a, b, c)).shouldNotBeNull()

        saved.songs shouldBe listOf(a, b, c)
        saved.shuffleSongs shouldBe listOf(c, b, a)
        saved.position shouldBe 0
    }

    @Test
    fun `a saved queue none of whose songs are left reads as none`() = runTest {
        writer.saveQueue(listOf(a, b), listOf(a, b))

        manager.readSavedQueue(ShuffleMode.Off, 0, songsById = lookUp()).shouldBeNull()
        PlaybackPreferenceManager(InMemoryKeyValueStore()).readSavedQueue(ShuffleMode.Off, 0, songsById = lookUp(a)).shouldBeNull()
    }

    @Test
    fun `marks are saved against the saved ids in both orders and read back`() = runTest {
        writer.saveQueue(listOf(a, opened, b, c), listOf(c, a, opened, b), marks = listOf(false, true, true, false), shuffleMarks = listOf(false, false, true, true))

        manager.queueMarks shouldBe "010"
        manager.shuffleQueueMarks shouldBe "001"
        val saved = manager.readSavedQueue(ShuffleMode.Off, 0, songsById = lookUp(a, b, c)).shouldNotBeNull()
        saved.marks shouldBe listOf(false, true, false)
        saved.shuffleMarks shouldBe listOf(false, false, true)
    }

    @Test
    fun `the marks stay on their own songs when a song has gone from the library`() = runTest {
        writer.saveQueue(listOf(a, b, c), listOf(c, b, a), marks = listOf(false, false, true), shuffleMarks = listOf(true, false, false))

        val saved = manager.readSavedQueue(ShuffleMode.Off, 0, songsById = lookUp(a, c)).shouldNotBeNull()

        saved.marks shouldBe listOf(false, true)
        saved.shuffleMarks shouldBe listOf(true, false)
    }

    @Test
    fun `a queue saved without marks or with marks that do not fit it reads as unmarked`() = runTest {
        manager.queueIds = "1,2,3"
        manager.shuffleQueueIds = "3,2,1"
        val old = manager.readSavedQueue(ShuffleMode.Off, 0, songsById = lookUp(a, b, c)).shouldNotBeNull()

        manager.queueMarks = "01"
        manager.shuffleQueueMarks = "10"
        val short = manager.readSavedQueue(ShuffleMode.Off, 0, songsById = lookUp(a, b, c)).shouldNotBeNull()

        // Each fits its ids but they name different songs.
        manager.queueMarks = "100"
        manager.shuffleQueueMarks = "100"
        val disagreeing = manager.readSavedQueue(ShuffleMode.Off, 0, songsById = lookUp(a, b, c)).shouldNotBeNull()

        listOf(old, short, disagreeing).forEach { saved ->
            saved.marks shouldBe listOf(false, false, false)
            saved.shuffleMarks shouldBe listOf(false, false, false)
        }
    }

    private val library = (1L..8L).map { song(it) }

    private suspend fun readCapped(
        queuePosition: Int,
        shuffleMode: ShuffleMode = ShuffleMode.Off,
        maxSize: Int = 3,
        gone: Set<Long> = emptySet(),
        lookedUp: MutableList<Long> = mutableListOf()
    ) = manager.readSavedQueue(shuffleMode, queuePosition, maxSize) { ids ->
        lookedUp += ids
        library.filter { it.id in ids && it.id !in gone }.associateBy { it.id }
    }.shouldNotBeNull()

    private fun SavedQueueSongs.ids() = songs.map { it.id }

    @Test
    fun `a long queue keeps the run around the position and looks no other song up`() = runTest {
        manager.queueIds = "1,2,3,4,5,6,7,8"
        val lookedUp = mutableListOf<Long>()

        val middle = readCapped(queuePosition = 4, lookedUp = lookedUp)

        middle.ids() shouldBe listOf(4L, 5L, 6L)
        middle.position shouldBe 1
        lookedUp shouldBe listOf(4L, 5L, 6L)
    }

    @Test
    fun `near either end the run is extended the other way`() = runTest {
        manager.queueIds = "1,2,3,4,5,6,7,8"

        val start = readCapped(queuePosition = 0)
        val end = readCapped(queuePosition = 7)

        start.ids() shouldBe listOf(1L, 2L, 3L)
        start.position shouldBe 0
        end.ids() shouldBe listOf(6L, 7L, 8L)
        end.position shouldBe 2
    }

    @Test
    fun `with shuffle on the run is taken from the shuffled order and the queue order holds the same songs`() = runTest {
        manager.queueIds = "1,2,3,4,5,6,7,8"
        manager.shuffleQueueIds = "8,3,6,1,5,2,7,4"
        val lookedUp = mutableListOf<Long>()

        val saved = readCapped(queuePosition = 3, shuffleMode = ShuffleMode.On, lookedUp = lookedUp)

        saved.shuffleSongs?.map { it.id } shouldBe listOf(6L, 1L, 5L)
        saved.ids() shouldBe listOf(1L, 5L, 6L)
        saved.position shouldBe 1
        lookedUp.toSet() shouldBe setOf(1L, 5L, 6L)
    }

    @Test
    fun `with shuffle off the saved shuffled order is cut to the songs of the run`() = runTest {
        manager.queueIds = "1,2,3,4,5,6,7,8"
        manager.shuffleQueueIds = "8,3,6,1,5,2,7,4"

        val saved = readCapped(queuePosition = 1)

        saved.ids() shouldBe listOf(1L, 2L, 3L)
        saved.shuffleSongs?.map { it.id } shouldBe listOf(3L, 1L, 2L)
    }

    @Test
    fun `a repeated song is cut copy by copy with its mark`() = runTest {
        manager.queueIds = "1,2,1,3,1,4"
        manager.shuffleQueueIds = "4,1,3,1,2,1"
        manager.queueMarks = "001000"
        manager.shuffleQueueMarks = "010000"

        val saved = readCapped(queuePosition = 2, shuffleMode = ShuffleMode.On)

        saved.shuffleSongs?.map { it.id } shouldBe listOf(1L, 3L, 1L)
        saved.shuffleMarks shouldBe listOf(true, false, false)
        saved.ids() shouldBe listOf(1L, 1L, 3L)
        saved.marks shouldBe listOf(false, true, false)
    }

    @Test
    fun `marks that disagree outside the run are still dropped`() = runTest {
        manager.queueIds = "1,2,3,4,5"
        manager.shuffleQueueIds = "1,2,3,4,5"
        manager.queueMarks = "01000"
        manager.shuffleQueueMarks = "01001"

        readCapped(queuePosition = 1).marks shouldBe listOf(false, false, false)
    }

    @Test
    fun `a current song gone from a long queue restores the one after it from the start`() = runTest {
        manager.queueIds = "1,2,3,4,5,6,7,8"

        val saved = readCapped(queuePosition = 4, gone = setOf(5L))

        saved.ids() shouldBe listOf(4L, 6L)
        saved.position shouldBe 1
        saved.fromStart shouldBe true
    }

    @Test
    fun `a queue exactly at the maximum is left as saved`() = runTest {
        manager.queueIds = "1,2,3"
        manager.shuffleQueueIds = "3,1,2"

        val saved = readCapped(queuePosition = 2)

        saved.ids() shouldBe listOf(1L, 2L, 3L)
        saved.shuffleSongs?.map { it.id } shouldBe listOf(3L, 1L, 2L)
        saved.position shouldBe 2
    }

    @Test
    fun `a song resumes from the saved position or else its own start`() {
        val podcast = song(4, path = "/podcasts/4.mp3", playbackPosition = 60_000)

        manager.resumePosition(podcast) shouldBe 60_000 - 5_000
        manager.resumePosition(a) shouldBe 0
        manager.playbackPosition = 1234
        manager.resumePosition(podcast) shouldBe 1234
    }
}
