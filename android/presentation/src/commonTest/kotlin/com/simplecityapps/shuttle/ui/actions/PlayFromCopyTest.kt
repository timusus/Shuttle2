package com.simplecityapps.shuttle.ui.actions

import com.simplecityapps.createSong
import com.simplecityapps.fakes.FakePlaybackOperations
import com.simplecityapps.fakes.FakeQueueOperations
import com.simplecityapps.playback.PlaybackPolicy
import com.simplecityapps.playback.queue.QueueItem
import com.simplecityapps.playback.queue.QueueState
import com.simplecityapps.playback.queue.ShuffleMode
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.Song
import io.kotest.matchers.shouldBe
import kotlin.test.Test
import kotlinx.coroutines.test.runTest

class PlayFromCopyTest {
    private val queue = FakeQueueOperations()
    private val playback = FakePlaybackOperations()
    private val playFromCopy = PlayFromCopy(queue, playback, playback, PlaySongs(queue, playback))

    private val local = createSong(id = 1, mediaProvider = MediaProviderType.Shuttle)
    private val emby = createSong(id = 2, mediaProvider = MediaProviderType.Emby, path = "emby://2")
    private val merged = local.copy(copies = listOf(local, emby))

    private fun item(uid: Long, song: Song, current: Boolean = false) = QueueItem(uid = uid, song = song, isCurrent = current)

    private fun queueOf(vararg items: QueueItem, current: QueueItem? = items.firstOrNull { it.isCurrent }) {
        queue.queueStateFlow.value = QueueState(items = items.toList(), currentItem = current, currentPosition = current?.let { items.indexOf(it) })
    }

    // Where the player puts the song in the presented queue: not always right after the current item, as when shuffled.
    private fun insertAt(index: Int, uid: Long): (List<Song>) -> Unit = { songs ->
        val state = queue.queueStateFlow.value
        val items = state.items.toMutableList().apply { add(index.coerceAtMost(size), item(uid, songs.single())) }
        queue.queueStateFlow.value = state.copy(items = items, currentPosition = state.currentItem?.let { items.indexOf(it) })
    }

    @Test
    fun `with nothing playing the chosen copy starts a queue`() = runTest {
        playFromCopy(merged, emby)

        queue.lastSetQueue!!.single().id shouldBe 2
        queue.lastSetQueue!!.single().copies.map { it.id } shouldBe listOf(2L, 1L)
        playback.loadedPlayWhenReady shouldBe listOf(true)
    }

    // Where the player starts the current item: where a load says, else where the policy does. A bare skip starts at 0.
    private fun startedAt(): Int? = playback.loadedPositions.lastOrNull()
        ?: queue.queueStateFlow.value.currentItem?.song?.takeIf { playback.loadedPositions.isNotEmpty() }?.let(PlaybackPolicy::startOf)

    @Test
    fun `with a queue the chosen copy of a book resumes its place`() = runTest {
        val book = createSong(id = 1, path = "/audiobook/1.mp3", duration = 200_000).copy(playbackPosition = 60_000)
        val server = createSong(id = 2, path = "emby://2", duration = 200_000, mediaProvider = MediaProviderType.Emby, lastPlayed = null, lastCompleted = null)
        queueOf(item(0, createSong(id = 9), current = true))
        playback.onPlayNext = insertAt(1, uid = 10)

        playFromCopy(book.copy(copies = listOf(book, server)), server)

        queue.queueStateFlow.value.currentItem?.uid shouldBe 10
        startedAt() shouldBe 55_000
        playback.loadedPlayWhenReady shouldBe listOf(true)
    }

    @Test
    fun `with a queue the chosen copy of a music track starts from the beginning`() = runTest {
        val played = local.copy(duration = 200_000, playbackPosition = 60_000)
        queueOf(item(0, createSong(id = 9), current = true))
        playback.onPlayNext = insertAt(1, uid = 10)

        playFromCopy(played.copy(copies = listOf(played, emby)), emby)

        queue.queueStateFlow.value.currentItem?.uid shouldBe 10
        startedAt() shouldBe 0
        playback.loadedPlayWhenReady shouldBe listOf(true)
    }

    private val book = createSong(id = 1, path = "/audiobook/1.mp3", duration = 200_000).copy(playbackPosition = 60_000)
    private val serverBook = createSong(id = 2, path = "emby://2", duration = 200_000, mediaProvider = MediaProviderType.Emby, lastPlayed = null, lastCompleted = null)
    private val mergedBook = book.copy(copies = listOf(book, serverBook))

    // The player is at [livePosition] until the queue changes, not at the place the queued song was read with.
    private suspend fun switchCopyOfCurrent(song: Song, copy: Song, livePosition: Int?) {
        queueOf(item(0, song, current = true))
        playback.savedProgress = livePosition
        playback.onPlayNext = { songs ->
            insertAt(1, uid = 10)(songs)
            playback.savedProgress = 0
        }
        playFromCopy(song, copy)
    }

    @Test
    fun `switching the copy of the book now playing carries on from the live position`() = runTest {
        switchCopyOfCurrent(mergedBook, serverBook, livePosition = 150_000)

        startedAt() shouldBe 150_000
    }

    @Test
    fun `switching the copy of the music now playing starts from the beginning`() = runTest {
        switchCopyOfCurrent(merged, emby, livePosition = 150_000)

        startedAt() shouldBe 0
    }

    @Test
    fun `switching the copy of a book in its last moments starts it over`() = runTest {
        switchCopyOfCurrent(mergedBook, serverBook, livePosition = 198_000)

        startedAt() shouldBe 0
    }

    @Test
    fun `with no live position the book now current resumes its place`() = runTest {
        switchCopyOfCurrent(mergedBook, serverBook, livePosition = null)

        startedAt() shouldBe 55_000
    }

    @Test
    fun `switching from a copy of a book that never started resumes its place`() = runTest {
        switchCopyOfCurrent(mergedBook, serverBook, livePosition = 0)

        startedAt() shouldBe 55_000
    }

    @Test
    fun `a book that is not current resumes its own place`() = runTest {
        queueOf(item(0, createSong(id = 9), current = true))
        playback.savedProgress = 150_000
        playback.onPlayNext = insertAt(1, uid = 10)

        playFromCopy(mergedBook, serverBook)

        startedAt() shouldBe 55_000
    }

    @Test
    fun `with a queue a copy that fails to load is a failure`() = runTest {
        queueOf(item(0, createSong(id = 9), current = true))
        playback.onPlayNext = insertAt(1, uid = 10)
        playback.loadResult = Result.failure(IllegalStateException("unreachable"))

        playFromCopy(merged, emby) shouldBe PlaySongs.Result.Failure("unreachable")
    }

    @Test
    fun `while another song plays the chosen copy is queued after it and skipped to`() = runTest {
        val current = item(0, createSong(id = 9), current = true)
        queueOf(current, item(1, createSong(id = 8)))
        playback.onPlayNext = insertAt(1, uid = 10)

        val result = playFromCopy(merged, emby)

        result shouldBe PlaySongs.Result.Success
        playback.playedNext.single().copies.map { it.id } shouldBe listOf(2L, 1L)
        queue.queueStateFlow.value.currentPosition shouldBe 1
    }

    @Test
    fun `shuffled the inserted copy is skipped to by its place in the queue`() = runTest {
        queue.shuffleModeFlow.value = ShuffleMode.On
        val current = item(0, createSong(id = 9), current = true)
        queueOf(current, item(1, createSong(id = 8)), item(2, createSong(id = 7)))
        playback.onPlayNext = insertAt(2, uid = 10)

        playFromCopy(merged, emby)

        queue.queueStateFlow.value.currentPosition shouldBe 2
    }

    @Test
    fun `when the song is already current the chosen copy replaces it`() = runTest {
        val current = item(0, local, current = true)
        queueOf(current, item(1, createSong(id = 8)))
        playback.onPlayNext = insertAt(1, uid = 10)

        playFromCopy(merged, emby)

        queue.queueStateFlow.value.currentItem?.uid shouldBe 10
        playback.calls shouldBe listOf("removeQueueItem(0)", "play()")
    }

    @Test
    fun `when another copy of the song is current it is replaced too`() = runTest {
        val current = item(0, emby, current = true)
        queueOf(current)
        playback.onPlayNext = insertAt(1, uid = 10)

        playFromCopy(merged, local)

        queue.queueStateFlow.value.currentItem?.uid shouldBe 10
        playback.calls shouldBe listOf("removeQueueItem(0)", "play()")
    }

    @Test
    fun `a queue with no current item is kept and the copy goes on its end`() = runTest {
        queueOf(item(0, createSong(id = 8)), item(1, createSong(id = 7)), current = null)
        playback.onAddToQueue = insertAt(2, uid = 10)

        val result = playFromCopy(merged, emby)

        result shouldBe PlaySongs.Result.Success
        queue.lastSetQueue shouldBe null
        playback.addedToQueue.single().id shouldBe 2
        queue.queueStateFlow.value.currentPosition shouldBe 2
    }

    @Test
    fun `a full queue drops its last item to take the chosen copy`() = runTest {
        queueOf(item(0, createSong(id = 9), current = true), item(1, createSong(id = 8)), item(2, createSong(id = 7)))
        playback.room = 0
        // The player makes the room itself when playing next.
        playback.onPlayNext = { songs ->
            val state = queue.queueStateFlow.value
            queue.queueStateFlow.value = state.copy(items = state.items.dropLast(1))
            insertAt(1, uid = 10)(songs)
        }

        playFromCopy(merged, emby) shouldBe PlaySongs.Result.Success

        queue.queueStateFlow.value.items.map { it.uid } shouldBe listOf(0L, 10L, 1L)
        queue.queueStateFlow.value.currentPosition shouldBe 1
    }

    @Test
    fun `a full queue with no current item drops its last item to take the chosen copy`() = runTest {
        queueOf(item(0, createSong(id = 8)), item(1, createSong(id = 7)), current = null)
        playback.room = 0
        playback.onRemoveQueueItem = { removed ->
            val state = queue.queueStateFlow.value
            queue.queueStateFlow.value = state.copy(items = state.items.filterNot { it.uid == removed.uid })
        }
        playback.onAddToQueue = insertAt(1, uid = 10)

        playFromCopy(merged, emby) shouldBe PlaySongs.Result.Success

        queue.queueStateFlow.value.items.map { it.uid } shouldBe listOf(0L, 10L)
    }

    @Test
    fun `a copy that never reaches the queue is a failure`() = runTest {
        queueOf(item(0, createSong(id = 9), current = true))

        val result = playFromCopy(merged, emby)

        result shouldBe PlaySongs.Result.Failure(null)
        playback.calls shouldBe emptyList()
    }
}
