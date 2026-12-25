package com.simplecityapps.shuttle.analytics

import com.simplecityapps.createSong
import com.simplecityapps.fakes.FakeInstallMilestones
import com.simplecityapps.fakes.FakeMediaSources
import com.simplecityapps.fakes.FakePlaybackOperations
import com.simplecityapps.fakes.FakeQueueOperations
import com.simplecityapps.fakes.FakeSongImportStateProvider
import com.simplecityapps.fakes.FakeSongRepository
import com.simplecityapps.fakes.RecordingAnalytics
import com.simplecityapps.mediaprovider.SongImportState
import com.simplecityapps.playback.PlaybackState
import com.simplecityapps.playback.SongLoadFailure
import com.simplecityapps.playback.queue.QueueItem
import com.simplecityapps.playback.queue.QueueState
import com.simplecityapps.shuttle.model.MediaProviderType
import io.kotest.matchers.collections.shouldContainExactly
import kotlin.test.Test
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class ActivationWatcherTest {
    private val recorder = RecordingAnalytics()

    @Test
    fun `a first import with songs reports its size as a bucket and an empty one reports a failure`() = runTest(UnconfinedTestDispatcher()) {
        val imports = FakeSongImportStateProvider()
        val songs = FakeSongRepository().also { it.setSongs(listOf(createSong(id = 1, mediaProvider = MediaProviderType.Shuttle))) }
        ActivationWatcher(ActivationAnalytics(recorder, FakeInstallMilestones()), FakePlaybackOperations(), FakeQueueOperations(), imports, FakeMediaSources(), songs, backgroundScope).start()

        imports.setState(SongImportState.ImportProgress(MediaProviderType.Shuttle, null, null))
        imports.setState(SongImportState.ImportComplete(MediaProviderType.Shuttle, null))
        imports.setState(SongImportState.ImportProgress(MediaProviderType.Plex, null, null))
        imports.setState(SongImportState.ImportComplete(MediaProviderType.Plex, null))

        recorder.events.map { it.name to it.properties } shouldContainExactly listOf(
            "import_completed" to mapOf("provider" to "shuttle", "song_count_bucket" to "1-99"),
            "import_failed" to mapOf("provider" to "plex", "reason" to "empty")
        )
    }

    @Test
    fun `playback starting reports the source of the current song`() = runTest(UnconfinedTestDispatcher()) {
        val playback = FakePlaybackOperations()
        val queue = FakeQueueOperations()
        ActivationWatcher(ActivationAnalytics(recorder, FakeInstallMilestones()), playback, queue, FakeSongImportStateProvider(), FakeMediaSources(), FakeSongRepository(), backgroundScope).start()
        val item = QueueItem(1, createSong(id = 1, mediaProvider = MediaProviderType.Jellyfin), true)
        queue.queueStateFlow.value = QueueState(listOf(item), item, 0)

        playback.playbackStateFlow.value = PlaybackState.Playing

        recorder.events.map { it.name } shouldContainExactly listOf("playback_started")
    }

    @Test
    fun `a stream the server refuses is reported as a refusal`() = runTest(UnconfinedTestDispatcher()) {
        val playback = FakePlaybackOperations()
        ActivationWatcher(ActivationAnalytics(recorder, FakeInstallMilestones()), playback, FakeQueueOperations(), FakeSongImportStateProvider(), FakeMediaSources(), FakeSongRepository(), backgroundScope).start()

        playback.loadFailure.value = SongLoadFailure(1, createSong(id = 1, mediaProvider = MediaProviderType.Jellyfin), serverUnreachable = false, refused = true)

        recorder.events.map { it.name to it.properties } shouldContainExactly listOf(
            "playback_error" to mapOf("kind" to "refused", "network" to false, "source_type" to "jellyfin")
        )
    }
}
