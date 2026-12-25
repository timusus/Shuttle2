package com.simplecityapps.playback.queue

import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.test.utils.TestExoPlayerBuilder
import com.simplecityapps.playback.engine.SongUriResolver
import com.simplecityapps.playback.exoplayer.MediaResolver
import com.simplecityapps.playback.exoplayer.ResolvedMedia
import com.simplecityapps.playback.fakes.RecordingFatalErrors
import com.simplecityapps.playback.settings.PlaybackSettings
import com.simplecityapps.playback.spec.PlaybackHarness.Companion.song
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import com.simplecityapps.shuttle.settings.SettingsStore
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldNotBeInstanceOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The queue's songs live in [QueueEntries] alone: an item's tag only keys into it, and what leaves the queue leaves it. */
// Robolectric: drives a real TestExoPlayerBuilder-backed ExoPlayer, whose timeline holds the items.
@RunWith(RobolectricTestRunner::class)
class QueueEntriesTest {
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

    private fun setQueue(songs: List<Song>) = runBlocking {
        val newQueue = queue.buildQueue(songs, null, 0)
        queue.setQueueIfContentVersion(queue.queueStateFlow.value.contentVersion, newQueue, ShuffleMode.Off)
    }

    private fun uids() = queue.queueStateFlow.value.items.map { it.uid }

    private fun songIds() = (0 until player.mediaItemCount).map { player.getMediaItemAt(it).queueEntry.song.id }

    @Test
    fun `an item's tag holds neither the entry nor its song`() {
        val tag = song(1).toQueueEntry().toMediaItem().localConfiguration?.tag

        tag.shouldNotBeInstanceOf<QueueEntry>()
        tag.shouldNotBeInstanceOf<Song>()
    }

    @Test
    fun `a queue's items resolve their entries through the map`() {
        setQueue(songs)

        songIds() shouldBe listOf(1L, 2L, 3L, 4L)
        uids().map { uid -> QueueEntries[uid]?.song?.id } shouldBe listOf(1L, 2L, 3L, 4L)
    }

    @Test
    fun `removing an item drops its entry and keeps the others`() {
        setQueue(songs)
        val before = uids()

        queue.remove(queue.queueStateFlow.value.items.filter { it.song.id in setOf(2L, 3L) })

        QueueEntries[before[1]] shouldBe null
        QueueEntries[before[2]] shouldBe null
        songIds() shouldBe listOf(1L, 4L)
    }

    @Test
    fun `clearing the queue drops every entry`() {
        setQueue(songs)
        val before = uids()

        queue.clear()

        before.map { uid -> QueueEntries[uid] } shouldBe List(4) { null }
    }

    @Test
    fun `refreshing a song replaces its entry in place and resolves the new one`() {
        setQueue(songs)
        val before = uids()
        val renamed = song(2).copy(name = "renamed")

        queue.updateSongs(listOf(renamed))

        uids() shouldBe before
        QueueEntries[before[1]]?.song shouldBe renamed
        player.getMediaItemAt(1).queueEntry.song shouldBe renamed
        songIds() shouldBe listOf(1L, 2L, 3L, 4L)
    }

    @Test
    fun `a rescan that renumbers a device song's row keeps its item`() {
        val scanned = songs.map { it.copy(path = "/storage/emulated/0/Music/${it.id}.mp3", mediaProvider = MediaProviderType.MediaStore, externalId = "${it.id}") }
        setQueue(scanned)
        fun itemId() = player.currentTimeline.getWindow(1, Timeline.Window()).uid
        val before = itemId()

        queue.updateSongs(listOf(scanned[1].copy(externalId = "99")))

        itemId() shouldBe before
        player.getMediaItemAt(1).queueEntry.song.externalId shouldBe "99"
    }

    @Test
    fun `setting a new queue over an existing one leaves only the new entries`() {
        setQueue(songs.take(2))
        val old = uids()

        setQueue(songs.drop(2))

        old.map { uid -> QueueEntries[uid] } shouldBe List(2) { null }
        uids().map { uid -> QueueEntries[uid]?.song?.id } shouldBe listOf(3L, 4L)
    }
}
