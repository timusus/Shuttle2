package com.simplecityapps.playback.di

import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import androidx.core.content.getSystemService
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import com.simplecityapps.mediaprovider.repository.albums.AlbumRepository
import com.simplecityapps.mediaprovider.repository.artists.AlbumArtistRepository
import com.simplecityapps.mediaprovider.repository.playlists.PlaylistRepository
import com.simplecityapps.mediaprovider.repository.songs.SongRepository
import com.simplecityapps.playback.AudioEffectSessionManager
import com.simplecityapps.playback.BitPerfectOutput
import com.simplecityapps.playback.PlaybackOperations
import com.simplecityapps.playback.androidauto.MediaIdHelper
import com.simplecityapps.playback.dsp.replaygain.ReplayGainAudioProcessor
import com.simplecityapps.playback.engine.SongUriResolver
import com.simplecityapps.playback.exoplayer.AudioTrackMonitor
import com.simplecityapps.playback.exoplayer.EqualizerAudioProcessor
import com.simplecityapps.playback.exoplayer.ExoPlayerFactory
import com.simplecityapps.playback.mediasession.UriSongResolver
import com.simplecityapps.playback.persistence.PlaybackPreferenceManager
import com.simplecityapps.playback.persistence.QueueStore
import com.simplecityapps.playback.queue.QueueFacade
import com.simplecityapps.playback.queue.QueueOperations
import com.simplecityapps.playback.queue.QueueSongRefresher
import com.simplecityapps.playback.settings.PlaybackSettings
import com.simplecityapps.playback.sleeptimer.SleepTimer
import com.simplecityapps.shuttle.di.AppCoroutineScope
import com.simplecityapps.shuttle.di.ApplicationContext
import com.simplecityapps.shuttle.di.DefaultDispatcher
import com.simplecityapps.shuttle.di.FatalErrors
import com.simplecityapps.shuttle.di.IoDispatcher
import com.simplecityapps.shuttle.di.MainDispatcher
import com.simplecityapps.shuttle.di.MainImmediateDispatcher
import com.simplecityapps.shuttle.model.AlbumIndexProvider
import com.simplecityapps.shuttle.persistence.KeyValueStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.BindingContainer
import dev.zacsweers.metro.ContributesTo
import dev.zacsweers.metro.Provides
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope

@ContributesTo(AppScope::class)
@BindingContainer
class PlaybackModule {
    @SingleIn(AppScope::class)
    @Provides
    fun provideQueueFacade(
        player: ExoPlayer,
        activePlayer: Player,
        playbackSettings: PlaybackSettings,
        songUriResolver: SongUriResolver,
        @DefaultDispatcher defaultDispatcher: CoroutineDispatcher,
        @MainImmediateDispatcher mainImmediateDispatcher: CoroutineDispatcher,
        fatalErrors: FatalErrors,
        exoPlayerFactory: ExoPlayerFactory
    ): QueueFacade = QueueFacade(player, playbackSettings, songUriResolver, defaultDispatcher, mainImmediateDispatcher, fatalErrors, activePlayer, onSongsChanged = { exoPlayerFactory.crossfade.songsChanged() })

    @Provides
    fun provideQueueOperations(queueFacade: QueueFacade): QueueOperations = queueFacade

    @SingleIn(AppScope::class)
    @Provides
    fun provideQueueStore(
        activePlayer: Player,
        localPlayer: ExoPlayer,
        queueFacade: QueueFacade,
        playbackPreferenceManager: PlaybackPreferenceManager,
        songRepository: SongRepository,
        @AppCoroutineScope appCoroutineScope: CoroutineScope,
        @IoDispatcher ioDispatcher: CoroutineDispatcher,
        @MainImmediateDispatcher mainImmediateDispatcher: CoroutineDispatcher,
        @MainDispatcher mainDispatcher: CoroutineDispatcher
    ): QueueStore = QueueStore(activePlayer, localPlayer, queueFacade, playbackPreferenceManager, songRepository, appCoroutineScope, ioDispatcher, mainImmediateDispatcher, mainDispatcher)

    @SingleIn(AppScope::class)
    @Provides
    fun provideQueueSongRefresher(
        songRepository: SongRepository,
        queueOperations: QueueOperations,
        @AppCoroutineScope appCoroutineScope: CoroutineScope
    ): QueueSongRefresher = QueueSongRefresher(songRepository, queueOperations, appCoroutineScope)

    @SingleIn(AppScope::class)
    @Provides
    fun providePlaybackPreferenceManager(
        store: KeyValueStore
    ): PlaybackPreferenceManager = PlaybackPreferenceManager(store)

    @Provides
    fun provideMediaIdHelper(
        @ApplicationContext context: Context,
        playlistRepository: PlaylistRepository,
        artistRepository: AlbumArtistRepository,
        albumRepository: AlbumRepository,
        songRepository: SongRepository,
        albumIndex: AlbumIndexProvider,
        @IoDispatcher ioDispatcher: CoroutineDispatcher
    ): MediaIdHelper = MediaIdHelper(context, playlistRepository, artistRepository, albumRepository, songRepository, albumIndex, ioDispatcher)

    @Provides
    fun provideUriSongResolver(
        @ApplicationContext context: Context,
        songRepository: SongRepository,
        @IoDispatcher ioDispatcher: CoroutineDispatcher
    ): UriSongResolver = UriSongResolver(context, songRepository, ioDispatcher)

    @Provides
    fun provideAudioManager(
        @ApplicationContext context: Context
    ): AudioManager? = context.getSystemService()

    @Provides
    fun provideAudioEffectSessionManager(
        @ApplicationContext context: Context
    ): AudioEffectSessionManager = AudioEffectSessionManager(context)

    @SingleIn(AppScope::class)
    @Provides
    fun provideBitPerfectOutput(
        audioManager: AudioManager?,
        playbackSettings: PlaybackSettings,
        audioTrackMonitor: AudioTrackMonitor,
        equalizerAudioProcessor: EqualizerAudioProcessor,
        replayGainAudioProcessor: ReplayGainAudioProcessor,
        @AppCoroutineScope appCoroutineScope: CoroutineScope,
        @MainImmediateDispatcher mainImmediateDispatcher: CoroutineDispatcher
    ): BitPerfectOutput = BitPerfectOutput(audioManager, playbackSettings, audioTrackMonitor, equalizerAudioProcessor, replayGainAudioProcessor, appCoroutineScope, mainImmediateDispatcher)

    @SingleIn(AppScope::class)
    @Provides
    fun provideSleepTimer(
        playbackOperations: PlaybackOperations,
        queueOperations: QueueOperations,
        @AppCoroutineScope appCoroutineScope: CoroutineScope
    ): SleepTimer = SleepTimer(playbackOperations, queueOperations, appCoroutineScope, elapsedRealtime = SystemClock::elapsedRealtime)
}
