package com.simplecityapps.playback.queue

import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.test.utils.TestExoPlayerBuilder
import com.simplecityapps.playback.engine.SongUriResolver
import com.simplecityapps.playback.exoplayer.MediaResolver
import com.simplecityapps.playback.exoplayer.ResolvedMedia
import com.simplecityapps.playback.fakes.RecordingFatalErrors
import com.simplecityapps.playback.settings.PlaybackSettings
import com.simplecityapps.playback.spec.PlaybackHarness.Companion.song
import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import com.simplecityapps.shuttle.settings.SettingsStore
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** Which queue items count as outside the play context ([QueueItem.addedOutsideContext]). */
// Robolectric: drives a real TestExoPlayerBuilder-backed ExoPlayer, whose items carry the marks.
@RunWith(RobolectricTestRunner::class)
class QueueMarksTest {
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

    @After
    fun tearDown() {
        player.release()
    }

    private fun marks() = queue.queueStateFlow.value.items.map { it.addedOutsideContext }

    private fun setQueue(songs: List<com.simplecityapps.shuttle.model.Song>) = runBlocking {
        val newQueue = queue.buildQueue(songs, null, 0)
        queue.setQueueIfContentVersion(queue.queueStateFlow.value.contentVersion, newQueue, ShuffleMode.Off)
    }

    private fun addToQueue(
        songs: List<com.simplecityapps.shuttle.model.Song>,
        addedOutsideContext: Boolean = true
    ) = runBlocking { queue.addToQueue(songs, addedOutsideContext) }

    @Test
    fun `songs added to a queue are marked, and songs added to an empty queue are not`() {
        addToQueue(songs.take(2))
        marks() shouldBe listOf(false, false)

        addToQueue(songs.drop(2))
        marks() shouldBe listOf(false, false, true, true)
    }

    @Test
    fun `songs put back as part of the context are not marked`() {
        addToQueue(songs.take(2))
        addToQueue(songs.drop(2), addedOutsideContext = false)

        marks() shouldBe listOf(false, false, false, false)
    }

    @Test
    fun `setting a queue of the songs it holds makes them all its context`() {
        setQueue(songs.take(2))
        addToQueue(songs.drop(2))
        marks() shouldBe listOf(false, false, true, true)

        setQueue(songs)

        marks() shouldBe listOf(false, false, false, false)
    }
}
