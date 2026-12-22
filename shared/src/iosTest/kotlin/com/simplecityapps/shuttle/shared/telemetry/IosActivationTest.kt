package com.simplecityapps.shuttle.shared.telemetry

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
import com.simplecityapps.playback.queue.QueueItem
import com.simplecityapps.playback.queue.QueueState
import com.simplecityapps.shuttle.analytics.ActivationAnalytics
import com.simplecityapps.shuttle.analytics.ActivationWatcher
import com.simplecityapps.shuttle.model.MediaProviderType
import io.kotest.matchers.collections.shouldContainExactly
import kotlin.test.Test
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class IosActivationTest {
    private val recorder = RecordingAnalytics()

    @Test
    fun `a server import that finishes with songs and then playback starting reach analytics`() = runTest(UnconfinedTestDispatcher()) {
        val imports = FakeSongImportStateProvider()
        val playback = FakePlaybackOperations()
        val queue = FakeQueueOperations()
        val song = createSong(id = 1, mediaProvider = MediaProviderType.Jellyfin)
        val songs = FakeSongRepository().also { it.setSongs(listOf(song)) }
        ActivationWatcher(ActivationAnalytics(recorder, FakeInstallMilestones()), playback, queue, imports, FakeMediaSources(), songs, backgroundScope).start()

        imports.setState(SongImportState.ImportProgress(MediaProviderType.Jellyfin, null, null))
        imports.setState(SongImportState.ImportComplete(MediaProviderType.Jellyfin, null))
        val item = QueueItem(1, song, true)
        queue.queueStateFlow.value = QueueState(listOf(item), item, 0)
        playback.playbackStateFlow.value = PlaybackState.Playing

        recorder.events.map { it.name to it.properties } shouldContainExactly listOf(
            "import_completed" to mapOf("provider" to "jellyfin", "song_count_bucket" to "1-99"),
            "playback_started" to mapOf("source_type" to "jellyfin")
        )
    }
}
