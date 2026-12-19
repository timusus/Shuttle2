package com.simplecityapps.shuttle.appinitializers

import android.app.Application
import com.simplecityapps.mediaprovider.SongImportState
import com.simplecityapps.mediaprovider.SongImportStateProvider
import com.simplecityapps.mediaprovider.repository.songs.SongRepository
import com.simplecityapps.playback.PlaybackState
import com.simplecityapps.playback.PlaybackStateSource
import com.simplecityapps.playback.queue.QueueOperations
import com.simplecityapps.shuttle.analytics.ActivationAnalytics
import com.simplecityapps.shuttle.analytics.ImportFailureReason
import com.simplecityapps.shuttle.analytics.LocalSourceType
import com.simplecityapps.shuttle.analytics.PlaybackErrorKind
import com.simplecityapps.shuttle.di.AppCoroutineScope
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.ui.screens.sources.MediaSources
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Reports the install-to-playback funnel to [ActivationAnalytics] by watching state that already exists, so no
 * playback or import code knows about analytics. Each watcher reacts to a state change, never to a tick or a retry.
 */
class ActivationInitializer
@Inject
constructor(
    private val activation: ActivationAnalytics,
    private val playbackState: PlaybackStateSource,
    private val queue: QueueOperations,
    private val imports: SongImportStateProvider,
    private val mediaSources: MediaSources,
    private val songs: SongRepository,
    @AppCoroutineScope private val scope: CoroutineScope
) : AppInitializer {
    override fun init(application: Application) = start()

    internal fun start() {
        scope.launch {
            var before = mediaSources.enabledTypes.value
            mediaSources.enabledTypes.collect { now ->
                (now - before.toSet()).forEach { type ->
                    when (type) {
                        MediaProviderType.MediaStore -> activation.sourceAdded(LocalSourceType.Local)
                        MediaProviderType.Shuttle -> activation.sourceAdded(LocalSourceType.Saf)
                        else -> Unit
                    }
                }
                before = now
            }
        }

        scope.launch {
            playbackState.playbackStateFlow.collect { state ->
                if (state == PlaybackState.Playing) queue.getCurrentItem()?.let { activation.playbackStarted(it.song.mediaProvider) }
            }
        }

        scope.launch {
            playbackState.loadFailure.filterNotNull().collect { failure ->
                activation.playbackError(if (failure.serverUnreachable) PlaybackErrorKind.Connection else PlaybackErrorKind.Song, failure.serverUnreachable, failure.song.mediaProvider)
            }
        }

        scope.launch {
            playbackState.castDeviceFlow.filterNotNull().collect { activation.castSessionStarted() }
        }

        scope.launch {
            var before = imports.providerImportStates.value
            imports.providerImportStates.collect { now ->
                now.forEach { (provider, state) ->
                    if (state is SongImportState.ImportComplete && before[provider] is SongImportState.ImportProgress) {
                        launch { reportImportEnd(provider, state) }
                    }
                }
                before = now
            }
        }
    }

    private suspend fun reportImportEnd(
        provider: MediaProviderType,
        state: SongImportState.ImportComplete
    ) {
        if (state.error != null) {
            activation.importFailed(provider, ImportFailureReason.Error)
            return
        }
        val count = songs.countSongsByProvider().first()[provider] ?: 0
        if (count == 0) activation.importFailed(provider, ImportFailureReason.Empty) else activation.importCompleted(provider, count)
    }
}
