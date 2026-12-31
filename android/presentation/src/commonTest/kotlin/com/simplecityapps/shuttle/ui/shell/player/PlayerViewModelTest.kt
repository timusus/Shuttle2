package com.simplecityapps.shuttle.ui.shell.player

import androidx.lifecycle.SavedStateHandle
import com.simplecityapps.createPlatformFeatures
import com.simplecityapps.createPlaylist
import com.simplecityapps.createSong
import com.simplecityapps.fakes.FakeMediaSources
import com.simplecityapps.fakes.FakePlaybackOperations
import com.simplecityapps.fakes.FakePlaylistRepository
import com.simplecityapps.fakes.FakeQueueOperations
import com.simplecityapps.fakes.FakeSongImportStateProvider
import com.simplecityapps.fakes.FakeSongRepository
import com.simplecityapps.fakes.FakeSortPreferences
import com.simplecityapps.fakes.FakeSuggestionsRepository
import com.simplecityapps.fakes.TestMediaActions
import com.simplecityapps.fakes.fakeObserveCopyContext
import com.simplecityapps.fakes.importComplete
import com.simplecityapps.mediaprovider.SongImportState
import com.simplecityapps.mediaprovider.repository.playlists.PlaylistSortOrder
import com.simplecityapps.playback.CastDevice
import com.simplecityapps.playback.PlaybackProgress
import com.simplecityapps.playback.PlaybackState
import com.simplecityapps.playback.SongLoadFailure
import com.simplecityapps.playback.dsp.replaygain.ReplayGainMode
import com.simplecityapps.playback.persistence.NowPlayingSnapshot
import com.simplecityapps.playback.queue.QueueItem
import com.simplecityapps.playback.queue.QueueState
import com.simplecityapps.playback.queue.RepeatMode
import com.simplecityapps.playback.queue.ShuffleMode
import com.simplecityapps.playback.queue.clone
import com.simplecityapps.playback.settings.PlaybackSettings
import com.simplecityapps.playback.sleeptimer.SleepTimer
import com.simplecityapps.shuttle.entitlement.Entitlement
import com.simplecityapps.shuttle.entitlement.ProSource
import com.simplecityapps.shuttle.model.ArtistHeroArtwork
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.PlayContext
import com.simplecityapps.shuttle.model.Playlist
import com.simplecityapps.shuttle.model.SmartPlaylistId
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.persistence.GeneralPreferenceManager
import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import com.simplecityapps.shuttle.settings.AppearanceSettings
import com.simplecityapps.shuttle.settings.ArtworkSettings
import com.simplecityapps.shuttle.settings.NowPlayingImage
import com.simplecityapps.shuttle.settings.ObserveSetting
import com.simplecityapps.shuttle.settings.PlayerSettings
import com.simplecityapps.shuttle.settings.ReadSetting
import com.simplecityapps.shuttle.settings.SaveSetting
import com.simplecityapps.shuttle.settings.SettingsStore
import com.simplecityapps.shuttle.streaming.DeliveredFormat
import com.simplecityapps.shuttle.streaming.DeliveredFormats
import com.simplecityapps.shuttle.ui.actions.AvailableMediaActions
import com.simplecityapps.shuttle.ui.actions.LoadLyrics
import com.simplecityapps.shuttle.ui.actions.Lyrics
import com.simplecityapps.shuttle.ui.actions.LyricsSource
import com.simplecityapps.shuttle.ui.actions.MediaAction
import com.simplecityapps.shuttle.ui.actions.MediaActionMessage
import com.simplecityapps.shuttle.ui.actions.MediaActionResult
import com.simplecityapps.shuttle.ui.actions.MediaActionType
import com.simplecityapps.shuttle.ui.actions.MediaSelection
import com.simplecityapps.shuttle.ui.actions.ObserveFavouriteSongIds
import com.simplecityapps.shuttle.ui.actions.OnlineLyricsSource
import com.simplecityapps.shuttle.ui.actions.ToggleFavourite
import com.simplecityapps.shuttle.ui.screens.home.HomeItem
import com.simplecityapps.shuttle.ui.screens.home.ResolveHomeItems
import com.simplecityapps.shuttle.ui.screens.library.playlists.ObserveOrderedPlaylists
import com.simplecityapps.shuttle.ui.screens.settings.FakeSettingsEffects
import com.simplecityapps.shuttle.ui.theme.ArtworkSeed
import com.simplecityapps.shuttle.ui.theme.ArtworkSeedSource
import com.simplecityapps.shuttle.ui.theme.ObserveArtworkSeed
import io.kotest.matchers.shouldBe
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.time.Clock
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

/** The seed the fake artwork source extracts, as sRGB ARGB. */
private const val RED = 0xFFFF0000.toInt()

@OptIn(ExperimentalCoroutinesApi::class)
class PlayerViewModelTest {

    private val playbackOperations = FakePlaybackOperations()
    private val queueOperations = FakeQueueOperations()
    private var savedNowPlaying: NowPlayingSnapshot? = null
    private val playlistRepository = FakePlaylistRepository()
    private val songRepository = FakeSongRepository()
    private val sortPreferences = FakeSortPreferences()

    @Test
    fun `the playlist list follows the order chosen on the Playlists tab as it changes`() = runTest {
        val older = createPlaylist(id = 1, name = "Zebra")
        val newer = createPlaylist(id = 2, name = "Apple")
        playlistRepository.setPlaylists(listOf(older, newer))
        val lists = mutableListOf<List<Playlist>>()
        val viewModel = viewModel()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.playlists().collect { lists += it } }

        sortPreferences.sortOrderPlaylistList = PlaylistSortOrder.Name

        lists.last() shouldBe listOf(newer, older)
    }
    private val suggestionsRepository = FakeSuggestionsRepository()
    private val preferences = InMemoryKeyValueStore()
    private val settingsStore = SettingsStore(preferences)
    private val preferenceManager = GeneralPreferenceManager(preferences)
    private val settingsEffects = FakeSettingsEffects()
    private val seededSongs = mutableListOf<Song>()
    private val seedSource = object : ArtworkSeedSource {
        override suspend fun seedFor(song: Song): ArtworkSeed {
            seededSongs += song
            return ArtworkSeed.Available(RED)
        }

        override suspend fun seedFor(hero: ArtistHeroArtwork): ArtworkSeed = error("The player seeds from songs")
    }
    private val onlineLyricsEnabled = MutableStateFlow(false)
    private val onlineLyrics = object : OnlineLyricsSource {
        override val enabled: Flow<Boolean> = onlineLyricsEnabled

        override suspend fun lookup(song: Song): String? {
            onlineLyricsGate?.await()
            return onlineLyricsText.takeIf { onlineLyricsEnabled.value }
        }
    }
    private var onlineLyricsGate: CompletableDeferred<Unit>? = null
    private var onlineLyricsText: String? = "Online line"
    private val gatedSongs = MutableSharedFlow<Song>()
    private val replayGainModeSetting = ReplayGainModeSetting { PlaybackSettings.ReplayGain }
    private val deliveredFormats = DeliveredFormats()
    private val mediaSources = FakeMediaSources(MediaProviderType.Shuttle)
    private val importState = FakeSongImportStateProvider()

    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    /** What the Pro gate decides turning ReplayGain on from; Pro by default. */
    private var entitlement: Entitlement = Entitlement.Pro(ProSource.Lifetime)

    private fun TestScope.sleepTimer() = SleepTimer(playbackOperations, queueOperations, backgroundScope, UnconfinedTestDispatcher(testScheduler)) { testScheduler.currentTime }

    private fun TestScope.viewModel(
        savedStateHandle: SavedStateHandle = SavedStateHandle(),
        sleepTimer: SleepTimer = sleepTimer(),
    ): PlayerViewModel {
        val mediaActions = TestMediaActions(songRepository = songRepository, playlistRepository = playlistRepository, queueOperations = queueOperations, playbackOperations = playbackOperations)
        mediaActions.entitlement.value = entitlement
        return PlayerViewModel(
            queueOperations = queueOperations,
            observeQueueSource = ObserveQueueSource(ResolveHomeItems(suggestionsRepository, playlistRepository)),
            observePlayback = ObservePlayback(playbackOperations, queueOperations),
            playbackStateSource = playbackOperations,
            observeGatedServerSkip = ObserveGatedServerSkip { gatedSongs },
            controlPlayback = ControlPlayback(playbackOperations, queueOperations),
            editQueue = EditQueue(playbackOperations, queueOperations),
            observeFavouriteSongIds = ObserveFavouriteSongIds(songRepository),
            setFavourite = ToggleFavourite(songRepository),
            observeOrderedPlaylists = ObserveOrderedPlaylists(playlistRepository, sortPreferences),
            sleepTimer = SleepTimerState(sleepTimer, ControlSleepTimer(sleepTimer, preferenceManager), preferenceManager),
            observeSetting = ObserveSetting(settingsStore),
            saveSetting = SaveSetting(settingsStore),
            replayGainModeSetting = replayGainModeSetting,
            setReplayGainMode = SetReplayGainMode(SaveSetting(settingsStore), settingsEffects, replayGainModeSetting),
            observeNowPlayingDecor = ObserveNowPlayingDecor(ObserveArtworkSeed(seedSource, ObserveSetting(settingsStore)), ObserveSetting(settingsStore), deliveredFormats),
            castAvailability = { false },
            savedNowPlaying = { savedNowPlaying },
            clearQueue = ClearQueue(queueOperations, playbackOperations, playbackOperations),
            restoreQueue = RestoreQueue(queueOperations, playbackOperations),
            availableMediaActions = AvailableMediaActions(mediaActions.resolveSongs, mediaActions.songDownloader, createPlatformFeatures(), queueOperations, ObserveSetting(settingsStore), fakeObserveCopyContext()),
            mediaActionHandler = mediaActions.handler,
            observeLyrics = ObserveLyrics(LoadLyrics(songRepository, onlineLyrics)),
            mediaSources = mediaSources,
            importState = importState,
            savedStateHandle = savedStateHandle,
        ).also { viewModel ->
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }
        }
    }

    private fun songs(vararg names: String, album: String = "Album"): List<Song> = names.mapIndexed { index, name -> createSong(id = index.toLong(), name = name, album = album) }

    private fun queueOf(
        songs: List<Song>,
        current: Int = 0,
    ): QueueState {
        val items = songs.mapIndexed { index, song -> QueueItem(uid = 100L + index, song = song, isCurrent = index == current) }
        return QueueState.Empty.copy(items = items, currentItem = items.getOrNull(current), currentPosition = current, isRestored = true)
    }

    @Test
    fun `the queue says what it's playing from - and drops it for a queue started from nothing`() = runTest {
        val playlist = createPlaylist(id = 4, name = "Road trip")
        playlistRepository.setPlaylists(listOf(playlist))
        val viewModel = viewModel()

        queueOperations.queueStateFlow.value = queueOf(songs("A", "B")).copy(playContext = PlayContext.Playlist(4))
        viewModel.uiState.value.player.queueSource shouldBe HomeItem.PlaylistItem(playlist)

        queueOperations.queueStateFlow.value = queueOf(songs("C")).copy(playContext = PlayContext.SmartPlaylist(SmartPlaylistId.Favourites))
        viewModel.uiState.value.player.queueSource shouldBe HomeItem.SmartPlaylistItem(SmartPlaylistId.Favourites)

        queueOperations.queueStateFlow.value = queueOf(songs("D"))
        viewModel.uiState.value.player.queueSource shouldBe null
    }

    @Test
    fun `a queue started from a playlist the library no longer has says nothing about where it's from`() = runTest {
        val viewModel = viewModel()

        queueOperations.queueStateFlow.value = queueOf(songs("A")).copy(playContext = PlayContext.Playlist(9))

        viewModel.uiState.value.player.queueSource shouldBe null
    }

    @Test
    fun `the player has the current song's lyrics - and none for a song without`() = runTest {
        val viewModel = viewModel()
        val songs = songs("A", "B")
        songRepository.lyrics[songs[0].id] = "Line one"

        queueOperations.queueStateFlow.value = queueOf(songs)
        viewModel.uiState.value.player.lyrics shouldBe Lyrics("Line one", LyricsSource.Embedded)

        queueOperations.queueStateFlow.value = queueOf(songs, current = 1)
        viewModel.uiState.value.player.lyrics shouldBe null
    }

    @Test
    fun `two pop songs sharing a work tag show no movement`() = runTest {
        val viewModel = viewModel()
        val pop = List(2) { createSong(id = it + 1L, name = "Hold On", albumArtist = "Wilson Phillips").copy(genres = listOf("Pop"), work = "Hold On") }

        queueOperations.queueStateFlow.value = queueOf(pop, current = 1)
        viewModel.uiState.value.player.work shouldBe null
    }

    @Test
    fun `a song in a work shows its movement and ribbon - a lone song nothing - and nothing when the setting is off`() = runTest {
        val viewModel = viewModel()
        val first = createSong(id = 1, name = "Allegro", albumArtist = "Ines Varga", album = "Sonatas").copy(genres = listOf("Classical"), work = "Sonata No. 3", movementNumber = 1)
        val second = createSong(id = 2, name = "Adagio", albumArtist = "Ines Varga", album = "Sonatas").copy(genres = listOf("Classical"), work = "Sonata No. 3", movementNumber = 2)
        val lone = createSong(id = 3, name = "Allegro", albumArtist = "Ines Varga", album = "Sonatas").copy(movementName = "Allegro")
        val queue = listOf(first, second, lone)

        queueOperations.queueStateFlow.value = queueOf(queue, current = 1)
        viewModel.uiState.value.player.work?.movement shouldBe "II. Adagio"
        viewModel.uiState.value.player.work?.miniTitle shouldBe "Sonata No. 3"
        viewModel.uiState.value.player.work?.ribbon?.movementCount shouldBe 2
        viewModel.uiState.value.player.work?.ordinals shouldBe listOf("I", "II")

        queueOperations.queueStateFlow.value = queueOf(queue, current = 2)
        viewModel.uiState.value.player.work shouldBe null

        queueOperations.queueStateFlow.value = queueOf(queue, current = 1)
        SaveSetting(settingsStore)(AppearanceSettings.ClassicalDisplay, false)
        viewModel.uiState.value.player.work shouldBe null
    }

    @Test
    fun `turning on online lyrics looks up the song that is already playing`() = runTest {
        val viewModel = viewModel()
        queueOperations.queueStateFlow.value = queueOf(songs("A"))
        viewModel.uiState.value.player.lyrics shouldBe null

        onlineLyricsEnabled.value = true

        viewModel.uiState.value.player.lyrics?.text shouldBe "Online line"
    }

    @Test
    fun `toggling online lyrics keeps the shown lyrics rather than blanking them`() = runTest {
        val viewModel = viewModel()
        songRepository.lyrics[songs("A")[0].id] = "Line one"
        queueOperations.queueStateFlow.value = queueOf(songs("A"))
        val seen = mutableListOf<String?>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            viewModel.uiState.collect { seen += it.player.lyrics?.text }
        }
        seen.last() shouldBe "Line one"
        seen.clear()

        onlineLyricsEnabled.value = true
        onlineLyricsEnabled.value = false

        seen.none { it == null } shouldBe true
        viewModel.uiState.value.player.lyrics?.text shouldBe "Line one"
    }

    @Test
    fun `a finished lookup with no lyrics says where it looked`() = runTest {
        val viewModel = viewModel()
        queueOperations.queueStateFlow.value = queueOf(songs("A"))

        viewModel.uiState.value.player.missingLyrics shouldBe MissingLyrics.SearchedSong
    }

    @Test
    fun `a song with lyrics is not reported as missing them`() = runTest {
        val viewModel = viewModel()
        songRepository.lyrics[songs("A")[0].id] = "Line one"
        queueOperations.queueStateFlow.value = queueOf(songs("A"))

        viewModel.uiState.value.player.missingLyrics shouldBe null
    }

    @Test
    fun `missing lyrics are not reported while the online lookup runs`() = runTest {
        val viewModel = viewModel()
        val gate = CompletableDeferred<Unit>()
        onlineLyricsGate = gate
        queueOperations.queueStateFlow.value = queueOf(songs("B"))
        onlineLyricsEnabled.value = true

        viewModel.uiState.value.player.missingLyrics shouldBe null

        onlineLyricsText = null
        gate.complete(Unit)

        viewModel.uiState.value.player.missingLyrics shouldBe MissingLyrics.SearchedOnline
    }

    @Test
    fun `the Lyrics panel closes when the song has no lyrics`() = runTest {
        val viewModel = viewModel()
        val songs = songs("A", "B")
        songRepository.lyrics[songs[0].id] = "Line one"
        queueOperations.queueStateFlow.value = queueOf(songs)

        viewModel.showPanel(NowPlayingPanel.Lyrics)
        viewModel.uiState.value.player.panel shouldBe NowPlayingPanel.Lyrics

        queueOperations.queueStateFlow.value = queueOf(songs, current = 1)
        viewModel.uiState.value.player.panel shouldBe null
    }

    @Test
    fun `the Lyrics panel stays closed on a later song with lyrics after skipping past one without`() = runTest {
        val viewModel = viewModel()
        val songs = songs("A", "B", "C")
        songRepository.lyrics[songs[0].id] = "Line one"
        songRepository.lyrics[songs[2].id] = "Line three"
        queueOperations.queueStateFlow.value = queueOf(songs)
        viewModel.showPanel(NowPlayingPanel.Lyrics)

        queueOperations.queueStateFlow.value = queueOf(songs, current = 1)
        queueOperations.queueStateFlow.value = queueOf(songs, current = 2)

        viewModel.uiState.value.player.lyrics?.text shouldBe "Line three"
        viewModel.uiState.value.player.panel shouldBe null
    }

    @Test
    fun `a metadata update to the same song keeps its lyrics and the Lyrics panel open`() = runTest {
        val viewModel = viewModel()
        val songs = songs("A")
        songRepository.lyrics[songs[0].id] = "Line one"
        queueOperations.queueStateFlow.value = queueOf(songs)
        viewModel.showPanel(NowPlayingPanel.Lyrics)

        queueOperations.queueStateFlow.value = queueOf(listOf(songs[0].copy(playCount = 5)))

        viewModel.uiState.value.player.lyrics?.text shouldBe "Line one"
        viewModel.uiState.value.player.panel shouldBe NowPlayingPanel.Lyrics
    }

    @Test
    fun `the current song's transcode is what the player delivers - and the next song's own file has none`() = runTest {
        val transcoded = createSong(id = 1, name = "Transcoded").copy(path = "subsonic://song/1")
        val original = createSong(id = 2, name = "Original").copy(path = "subsonic://song/2")
        val viewModel = viewModel()
        queueOperations.queueStateFlow.value = queueOf(listOf(transcoded, original))

        deliveredFormats.record(transcoded.path, DeliveredFormat("MP3", 128))

        viewModel.uiState.value.player.delivered shouldBe DeliveredFormat("MP3", 128)

        queueOperations.queueStateFlow.value = queueOf(listOf(transcoded, original), current = 1)

        viewModel.uiState.value.player.delivered shouldBe null
    }

    @Test
    fun `RS-63 a cold start shows the saved song - where it was left - until the queue is restored`() = runTest {
        savedNowPlaying = NowPlayingSnapshot.of(createSong(id = 7, name = "Saved", album = "Album", duration = 180_000)).copy(positionMs = 42_000)
        val viewModel = viewModel()

        viewModel.uiState.value.player.hasQueue shouldBe true
        viewModel.uiState.value.player.current?.title shouldBe "Saved"
        viewModel.uiState.value.player.current?.album shouldBe "Album"
        viewModel.uiState.value.player.current?.durationMs shouldBe 180_000
        viewModel.uiState.value.progress shouldBe PlayerProgress(42_000, 180_000)

        // The restored queue takes over, even when its song isn't the saved one.
        queueOperations.queueStateFlow.value = queueOf(songs("Restored"))

        viewModel.uiState.value.player.current?.title shouldBe "Restored"
        viewModel.uiState.value.player.items.map { it.title } shouldBe listOf("Restored")
    }

    @Test
    fun `a restore that brings nothing back takes the saved song away`() = runTest {
        savedNowPlaying = NowPlayingSnapshot.of(createSong(id = 7, name = "Saved"))
        val viewModel = viewModel()

        queueOperations.queueStateFlow.value = QueueState.Empty.copy(isRestored = true)

        viewModel.uiState.value.player.hasQueue shouldBe false
        viewModel.uiState.value.player.current shouldBe null
    }

    @Test
    fun `play on the saved song plays once the queue is restored`() = runTest {
        savedNowPlaying = NowPlayingSnapshot.of(createSong(id = 7, name = "Saved"))
        val viewModel = viewModel()

        viewModel.togglePlayback()
        playbackOperations.calls shouldBe emptyList()

        queueOperations.queueStateFlow.value = queueOf(songs("Saved"))

        playbackOperations.calls shouldBe listOf("play()")
    }

    @Test
    fun `play on the saved song does nothing when the restore brings nothing back`() = runTest {
        savedNowPlaying = NowPlayingSnapshot.of(createSong(id = 7, name = "Saved"))
        val viewModel = viewModel()

        viewModel.togglePlayback()
        queueOperations.queueStateFlow.value = QueueState.Empty.copy(isRestored = true)

        playbackOperations.calls shouldBe emptyList()
        viewModel.uiState.value.player.hasQueue shouldBe false
    }

    @Test
    fun `an unrestored empty queue is unknown - so the saved level stands`() {
        QueueState.Empty.toPlayerUiState().hasQueue shouldBe null
    }

    @Test
    fun `a restored empty queue has no queue`() {
        QueueState.Empty.copy(isRestored = true).toPlayerUiState().hasQueue shouldBe false
    }

    @Test
    fun `items map to songs marked played - current or upcoming`() {
        val state = queueOf(songs("One", "Two", "Three"), current = 1).toPlayerUiState()
        state.hasQueue shouldBe true
        state.items.map { it.title } shouldBe listOf("One", "Two", "Three")
        state.items.map { it.position } shouldBe listOf(QueuePosition.Played, QueuePosition.Current, QueuePosition.Upcoming)
        state.current?.title shouldBe "Two"
    }

    @Test
    fun `the state follows the queue - playback and modes`() = runTest {
        val viewModel = viewModel()
        queueOperations.queueStateFlow.value = queueOf(songs("One"))
        playbackOperations.playbackStateFlow.value = PlaybackState.Playing
        queueOperations.shuffleModeFlow.value = ShuffleMode.On
        queueOperations.repeatModeFlow.value = RepeatMode.One

        val state = viewModel.uiState.value.player
        state.current?.title shouldBe "One"
        state.playing shouldBe true
        state.shuffle shouldBe true
        state.repeatMode shouldBe S2RepeatMode.One

        playbackOperations.playbackStateFlow.value = PlaybackState.Loading
        viewModel.uiState.value.player.playing shouldBe false
    }

    @Test
    fun `a load buffers at once but the delayed signal never surfaces if it ends within the delay`() = runTest {
        val viewModel = viewModel()
        queueOperations.queueStateFlow.value = queueOf(songs("One"))

        playbackOperations.playbackStateFlow.value = PlaybackState.Loading
        advanceTimeBy(400)
        viewModel.uiState.value.player.buffering shouldBe true
        viewModel.uiState.value.player.bufferingDelayed shouldBe false

        playbackOperations.playbackStateFlow.value = PlaybackState.Playing
        advanceTimeBy(1_000)
        viewModel.uiState.value.player.buffering shouldBe false
        viewModel.uiState.value.player.bufferingDelayed shouldBe false
    }

    @Test
    fun `a load that outlasts the delay shows buffering until playback resumes`() = runTest {
        val viewModel = viewModel()
        queueOperations.queueStateFlow.value = queueOf(songs("One"))

        playbackOperations.playbackStateFlow.value = PlaybackState.Loading
        advanceTimeBy(600)
        viewModel.uiState.value.player.buffering shouldBe true
        viewModel.uiState.value.player.bufferingDelayed shouldBe true

        playbackOperations.playbackStateFlow.value = PlaybackState.Playing
        viewModel.uiState.value.player.buffering shouldBe false
        viewModel.uiState.value.player.bufferingDelayed shouldBe false
    }

    @Test
    fun `the state follows playback onto a Cast device and back`() = runTest {
        val viewModel = viewModel()
        queueOperations.queueStateFlow.value = queueOf(songs("One"))
        viewModel.uiState.value.player.castDevice shouldBe null

        playbackOperations.castDeviceFlow.value = CastDevice("Living Room TV")
        viewModel.uiState.value.player.castDevice shouldBe CastDevice("Living Room TV")

        playbackOperations.castDeviceFlow.value = null
        viewModel.uiState.value.player.castDevice shouldBe null
    }

    @Test
    fun `shuffle and repeat toggle the queue's modes`() = runTest {
        val viewModel = viewModel()
        queueOperations.queueStateFlow.value = queueOf(songs("One"))

        viewModel.toggleShuffle()
        viewModel.cycleRepeatMode()

        viewModel.uiState.value.player.shuffle shouldBe true
        viewModel.uiState.value.player.repeatMode shouldBe S2RepeatMode.All
    }

    @Test
    fun `transport actions reach playback`() = runTest {
        val viewModel = viewModel()
        viewModel.togglePlayback()
        viewModel.skipToNext()
        viewModel.skipToPrevious()
        viewModel.seekTo(42_000)

        playbackOperations.calls shouldBe listOf("togglePlayback()", "skipToNext(true)", "skipToPrev()", "seekTo(42000)")
    }

    @Test
    fun `progress falls back to the song's saved position until playback reports one`() = runTest {
        val viewModel = viewModel()
        queueOperations.queueStateFlow.value = queueOf(listOf(createSong(name = "One", duration = 200_000)))
        viewModel.uiState.value.progress shouldBe PlayerProgress(1, 200_000)

        playbackOperations.progressFlow.value = PlaybackProgress(position = 50_000, duration = 200_000)
        viewModel.uiState.value.progress shouldBe PlayerProgress(50_000, 200_000)
        viewModel.uiState.value.progress.fraction shouldBe 0.25f
    }

    @Test
    fun `how far a stream has loaded reaches the progress`() = runTest {
        val viewModel = viewModel()
        queueOperations.queueStateFlow.value = queueOf(listOf(createSong(name = "One", duration = 200_000)))
        playbackOperations.progressFlow.value = PlaybackProgress(position = 50_000, duration = 200_000, buffered = 120_000)
        viewModel.uiState.value.progress.bufferedMs shouldBe 120_000L
    }

    @Test
    fun `the total is the song's duration - as the queue rows show it - not the player's`() = runTest {
        val viewModel = viewModel()
        queueOperations.queueStateFlow.value = queueOf(listOf(createSong(name = "One", duration = 60_000)))
        playbackOperations.progressFlow.value = PlaybackProgress(position = 10_000, duration = 59_950)
        viewModel.uiState.value.progress shouldBe PlayerProgress(10_000, 60_000)
    }

    @Test
    fun `without a song duration the total is the player's`() = runTest {
        val viewModel = viewModel()
        queueOperations.queueStateFlow.value = queueOf(listOf(createSong(name = "One", duration = 0)))
        playbackOperations.progressFlow.value = PlaybackProgress(position = 10_000, duration = 59_950)
        viewModel.uiState.value.progress shouldBe PlayerProgress(10_000, 59_950)
    }

    @Test
    fun `the favourite follows the song's flag - and toggling sets then clears it`() = runTest {
        val song = songs("One").single()
        songRepository.setSongs(listOf(song))
        val viewModel = viewModel()
        queueOperations.queueStateFlow.value = queueOf(listOf(song))
        viewModel.uiState.value.player.favourite shouldBe false

        viewModel.toggleFavourite()
        viewModel.uiState.value.player.favourite shouldBe true
        songRepository.favouriteChanges shouldBe listOf(listOf(song.id) to true)

        viewModel.toggleFavourite()
        viewModel.uiState.value.player.favourite shouldBe false
        songRepository.favouriteChanges.last() shouldBe (listOf(song.id) to false)
    }

    @Test
    fun `a song already a favourite shows as one`() = runTest {
        val song = songs("One").single().copy(favouritedAt = Clock.System.now())
        songRepository.setSongs(listOf(song))
        val viewModel = viewModel()
        queueOperations.queueStateFlow.value = queueOf(listOf(song))
        viewModel.uiState.value.player.favourite shouldBe true
    }

    @Test
    fun `the seed follows the playing song's own artwork - and a queue change around it doesn't extract again`() = runTest {
        val viewModel = viewModel()
        val album = songs("One", "Two", album = "First")
        queueOperations.queueStateFlow.value = queueOf(album)
        viewModel.uiState.value.player.seed shouldBe ArtworkSeed.Available(RED)

        queueOperations.queueStateFlow.value = queueOf(album + createSong(id = 7, name = "Three", album = "Second"))
        seededSongs.map { it.name } shouldBe listOf("One")

        // A track on the same album can carry its own artwork, so it seeds on its own
        queueOperations.queueStateFlow.value = queueOf(album, current = 1)
        seededSongs.map { it.name } shouldBe listOf("One", "Two")
    }

    @Test
    fun `turning off Colour from artwork drops the seed - and no extraction runs`() = runTest {
        SaveSetting(settingsStore)(AppearanceSettings.ColourFromArtwork, false)
        val viewModel = viewModel()

        queueOperations.queueStateFlow.value = queueOf(songs("One"))

        viewModel.uiState.value.player.seed shouldBe ArtworkSeed.None
        seededSongs shouldBe emptyList()
    }

    @Test
    fun `now playing shows the album art until the setting asks for the artist image`() = runTest {
        val viewModel = viewModel()
        viewModel.uiState.value.player.nowPlayingImage shouldBe NowPlayingImage.AlbumArt

        SaveSetting(settingsStore)(ArtworkSettings.NowPlayingArtworkSource, NowPlayingImage.ArtistImage)

        viewModel.uiState.value.player.nowPlayingImage shouldBe NowPlayingImage.ArtistImage
    }

    @Test
    fun `the end label shows the time left until it is switched to the song's length and the choice is stored`() = runTest {
        val viewModel = viewModel()
        viewModel.uiState.value.player.showRemainingTime shouldBe true

        viewModel.setShowRemainingTime(false)

        viewModel.uiState.value.player.showRemainingTime shouldBe false
        ReadSetting(settingsStore)(PlayerSettings.ShowRemainingTime) shouldBe false
    }

    @Test
    fun `queue actions resolve rows by uid`() = runTest {
        val viewModel = viewModel()
        queueOperations.queueStateFlow.value = queueOf(songs("One", "Two", "Three", "Four"), current = 1)

        viewModel.skipToQueueItem(102)
        viewModel.moveQueueItem(103, afterUid = null)
        viewModel.moveQueueItem(102, afterUid = 101)
        viewModel.removeQueueItem(100)
        viewModel.playNext(103)
        viewModel.playNext(100)
        viewModel.playNext(101)

        playbackOperations.calls shouldBe listOf(
            "skipTo(2)",
            "moveQueueItem(3, 0)",
            "removeQueueItem(100)",
            // After the current song: a later one lands just after it, an earlier one takes its slot.
            "moveQueueItem(3, 2)",
            "moveQueueItem(0, 1)",
        )
    }

    @Test
    fun `a move resolves against the live queue - so rows added or removed mid-drag don't shift it`() = runTest {
        val viewModel = viewModel()
        val songs = songs("One", "Two", "Three", "Four")
        // The drag began on One, Two, Three, Four (uids 100-103): One was dragged to follow Three.
        queueOperations.queueStateFlow.value = queueOf(songs)
        // Before the drop, auto-advance and a removal changed the queue: Two is gone, a new row leads.
        val live = listOf(QueueItem(uid = 200, song = createSong(id = 9, name = "New"), isCurrent = true)) +
            queueOf(songs).items.filter { it.uid != 101L }.map { it.clone(isCurrent = false) }
        queueOperations.queueStateFlow.value = QueueState.Empty.copy(items = live, currentItem = live.first(), currentPosition = 0, isRestored = true)

        viewModel.moveQueueItem(100, afterUid = 102)

        // Live order New, One, Three, Four: One moves from 1 to just after Three, 2.
        playbackOperations.calls shouldBe listOf("moveQueueItem(1, 2)")
    }

    @Test
    fun `a move is dropped when the dragged row or its new neighbour has left the queue`() = runTest {
        val viewModel = viewModel()
        queueOperations.queueStateFlow.value = queueOf(songs("One", "Two", "Three"))

        viewModel.moveQueueItem(999, afterUid = 102)
        viewModel.moveQueueItem(100, afterUid = 999)

        playbackOperations.calls shouldBe emptyList<String>()
    }

    @Test
    fun `queueMove puts the row just after its neighbour`() {
        val uids = listOf(1L, 2L, 3L, 4L)
        queueMove(uids, 1, afterUid = 3) shouldBe (0 to 2)
        queueMove(uids, 4, afterUid = 1) shouldBe (3 to 1)
        queueMove(uids, 3, afterUid = null) shouldBe (2 to 0)
        queueMove(uids, 2, afterUid = 1) shouldBe null
        queueMove(uids, 1, afterUid = null) shouldBe null
    }

    @Test
    fun `removing a row reports it - and undo puts its song back where it was`() = runTest {
        val viewModel = viewModel()
        val (one, two, three, four) = songs("One", "Two", "Three", "Four")
        queueOperations.queueStateFlow.value = queueOf(listOf(one, two, three, four))

        viewModel.removeQueueItem(101)
        val removalId = viewModel.removalIds().single()
        queueOperations.queueStateFlow.value = queueOf(listOf(one, three, four))
        playbackOperations.onAddToQueue = { songs -> queueOperations.queueStateFlow.value = queueOf(listOf(one, three, four) + songs) }

        viewModel.undoRemoveQueueItem(removalId)
        playbackOperations.addedToQueue shouldBe listOf(two)
        // Re-added at the end (3), then back to where it was (1).
        playbackOperations.calls shouldBe listOf("removeQueueItem(101)", "moveQueueItem(3, 1)")

        // Undo is spent once used.
        viewModel.undoRemoveQueueItem(removalId)
        playbackOperations.addedToQueue shouldBe listOf(two)
    }

    @Test
    fun `undo puts a removed row back with the origin it had`() = runTest {
        val viewModel = viewModel()
        val (one, two, three) = songs("One", "Two", "Three")
        val items = listOf(
            QueueItem(uid = 100, song = one, isCurrent = true),
            QueueItem(uid = 101, song = two, isCurrent = false, addedOutsideContext = false),
            QueueItem(uid = 102, song = three, isCurrent = false, addedOutsideContext = true),
        )
        queueOperations.queueStateFlow.value = QueueState.Empty.copy(items = items, currentItem = items[0], currentPosition = 0, isRestored = true)

        viewModel.removeQueueItem(101)
        viewModel.undoRemoveQueueItem(viewModel.removalIds().last())
        viewModel.removeQueueItem(102)
        viewModel.undoRemoveQueueItem(viewModel.removalIds().last())

        playbackOperations.addedToQueue shouldBe listOf(two, three)
        playbackOperations.addedToQueueOutsideContext shouldBe listOf(false, true)
    }

    @Test
    fun `undoing two removals oldest first puts both rows back`() = runTest {
        val viewModel = viewModel()
        liveQueue("One", "Two", "Three", "Four")

        viewModel.removeQueueItem(101)
        viewModel.removeQueueItem(102)
        val (two, three) = viewModel.removalIds()
        viewModel.undoRemoveQueueItem(two)
        viewModel.undoRemoveQueueItem(three)

        queuedNames() shouldBe listOf("One", "Two", "Three", "Four")
    }

    @Test
    fun `undoing two removals newest first puts both rows back`() = runTest {
        val viewModel = viewModel()
        liveQueue("One", "Two", "Three", "Four")

        viewModel.removeQueueItem(102)
        viewModel.removeQueueItem(101)
        val (three, two) = viewModel.removalIds()
        viewModel.undoRemoveQueueItem(two)
        viewModel.undoRemoveQueueItem(three)

        queuedNames() shouldBe listOf("One", "Two", "Three", "Four")
    }

    @Test
    fun `a dismissed removal stays removed and the other still returns to its place`() = runTest {
        val viewModel = viewModel()
        liveQueue("One", "Two", "Three", "Four")

        viewModel.removeQueueItem(101)
        viewModel.removeQueueItem(102)
        val (two, three) = viewModel.removalIds()
        viewModel.dismissQueueItemRemoval(two)
        viewModel.undoRemoveQueueItem(two)
        viewModel.undoRemoveQueueItem(three)

        queuedNames() shouldBe listOf("One", "Three", "Four")
    }

    private fun PlayerViewModel.removalIds() = uiState.value.events.map { it.value }.filterIsInstance<PlayerUiEvent.QueueItemRemoved>().map { it.removalId }

    /** A queue that the fake player's edits change, as the real one does. */
    private fun liveQueue(vararg names: String) {
        queueOperations.queueStateFlow.value = queueOf(songs(*names))
        var nextUid = 200L
        playbackOperations.onRemoveQueueItem = { removed -> setItems { items -> items.filterNot { it.uid == removed.uid } } }
        playbackOperations.onAddToQueue = { songs -> setItems { items -> items + songs.map { QueueItem(uid = nextUid++, song = it, isCurrent = false) } } }
        playbackOperations.onMoveQueueItem = { from, to -> queueOperations.move(from, to) }
    }

    private fun setItems(change: (List<QueueItem>) -> List<QueueItem>) {
        queueOperations.queueStateFlow.update { it.copy(items = change(it.items)) }
    }

    private fun queuedNames() = queueOperations.queueStateFlow.value.items.map { it.song.name }

    @Test
    fun `undoing the removal of the last row leaves it at the end`() = runTest {
        val viewModel = viewModel()
        val (one, two) = songs("One", "Two")
        queueOperations.queueStateFlow.value = queueOf(listOf(one, two))

        viewModel.removeQueueItem(101)
        queueOperations.queueStateFlow.value = queueOf(listOf(one))
        playbackOperations.onAddToQueue = { songs -> queueOperations.queueStateFlow.value = queueOf(listOf(one) + songs) }
        viewModel.undoRemoveQueueItem(viewModel.removalIds().single())

        playbackOperations.addedToQueue shouldBe listOf(two)
        playbackOperations.calls shouldBe listOf("removeQueueItem(101)")
    }

    @Test
    fun `the song menus offer the shared actions that suit a song already in the queue`() = runTest {
        val viewModel = viewModel()

        val offered = viewModel.songActions(createSong(id = 1)).first()

        offered.none { it in setOf(MediaActionType.Play, MediaActionType.Shuffle, MediaActionType.PlayNext, MediaActionType.AddToQueue, MediaActionType.Delete) } shouldBe true
        offered.take(3) shouldBe listOf(MediaActionType.AddToPlaylist, MediaActionType.GoToAlbum, MediaActionType.GoToArtist)
        offered.last() shouldBe MediaActionType.Exclude
    }

    @Test
    fun `a song action reports the handler's result`() = runTest {
        val viewModel = viewModel()

        // The fake library has no albums, so Go to album finds nothing.
        viewModel.onMediaAction(MediaAction.GoToAlbum(MediaSelection.Songs(createSong(id = 1))))

        viewModel.uiState.value.events.map { it.value } shouldBe listOf(PlayerUiEvent.MediaActionDone(MediaActionResult.Message(MediaActionMessage.NotFound)))
    }

    @Test
    fun `clearing the queue reports it - and undo puts it back where it was`() = runTest {
        val viewModel = viewModel()
        val songs = songs("One", "Two", "Three")
        queueOperations.queueStateFlow.value = queueOf(songs, current = 1)
        playbackOperations.playbackStateFlow.value = PlaybackState.Playing
        playbackOperations.savedProgress = 30_000

        viewModel.clearQueue()
        viewModel.uiState.value.events.map { it.value } shouldBe listOf(PlayerUiEvent.QueueCleared(3))
        playbackOperations.calls shouldBe listOf("clearQueue()")

        viewModel.undoClearQueue()
        queueOperations.lastSetQueue shouldBe songs
        queueOperations.lastSetShuffleQueue shouldBe null
        queueOperations.lastSetQueuePosition shouldBe 1
        playbackOperations.loadedPositions shouldBe listOf(30_000)
        playbackOperations.calls shouldBe listOf("clearQueue()", "play()")

        // Undo is spent once used.
        viewModel.undoClearQueue()
        playbackOperations.loadedPositions shouldBe listOf(30_000)
    }

    @Test
    fun `clearing an empty queue does nothing`() = runTest {
        val viewModel = viewModel()
        queueOperations.queueStateFlow.value = QueueState.Empty.copy(isRestored = true)
        viewModel.clearQueue()
        playbackOperations.calls shouldBe emptyList<String>()
    }

    @Test
    fun `undo leaves a paused queue paused`() = runTest {
        val viewModel = viewModel()
        queueOperations.queueStateFlow.value = queueOf(songs("One"))
        viewModel.clearQueue()
        viewModel.undoClearQueue()
        playbackOperations.calls shouldBe listOf("clearQueue()")
        // A restored song that can't load stays where it was left, rather than the queue moving on (RS-56).
        playbackOperations.loadedSkipUnloadable shouldBe listOf(false)
    }

    @Test
    fun `the speed follows the player and the ReplayGain mode follows its setting`() = runTest {
        val viewModel = viewModel()
        viewModel.uiState.value.player.playbackSpeed shouldBe 1f

        viewModel.setPlaybackSpeed(1.5f)
        viewModel.uiState.value.player.playbackSpeed shouldBe 1.5f
        playbackOperations.getPlaybackSpeed() shouldBe 1.5f

        viewModel.setReplayGainMode(ReplayGainMode.Album)
        viewModel.uiState.value.player.replayGainMode shouldBe ReplayGainMode.Album
        ReadSetting(settingsStore)(PlaybackSettings.ReplayGain) shouldBe ReplayGainMode.Album
        settingsEffects.changes shouldBe listOf(PlaybackSettings.ReplayGain.key to ReplayGainMode.Album)
    }

    @Test
    fun `a free user whose trial is used up can still set Track and Album ReplayGain`() = runTest {
        entitlement = Entitlement.Free(trialUsed = true)
        val viewModel = viewModel()

        viewModel.setReplayGainMode(ReplayGainMode.Track)
        ReadSetting(settingsStore)(PlaybackSettings.ReplayGain) shouldBe ReplayGainMode.Track

        viewModel.setReplayGainMode(ReplayGainMode.Album)
        ReadSetting(settingsStore)(PlaybackSettings.ReplayGain) shouldBe ReplayGainMode.Album
        settingsEffects.changes shouldBe listOf(
            PlaybackSettings.ReplayGain.key to ReplayGainMode.Track,
            PlaybackSettings.ReplayGain.key to ReplayGainMode.Album,
        )
    }

    @Test
    fun `the sleep timer shows as running until it goes off - and remembers play to end`() = runTest {
        val viewModel = viewModel()
        queueOperations.queueStateFlow.value = queueOf(songs("One"))

        viewModel.startSleepTimer(durationMs = 5_000, playToEnd = true)
        viewModel.uiState.value.player.sleepTimerActive shouldBe true
        viewModel.uiState.value.player.sleepTimerPlayToEnd shouldBe true
        preferenceManager.sleepTimerPlayToEnd shouldBe true
        viewModel.sleepTimerRemaining().first() shouldBe 5_000

        viewModel.stopSleepTimer()
        viewModel.uiState.value.player.sleepTimerActive shouldBe false
        viewModel.sleepTimerRemaining().first() shouldBe null
    }

    @Test
    fun `an end of work sleep timer shows as running and waiting until stopped`() = runTest {
        val viewModel = viewModel()
        val movements = listOf(
            createSong(id = 1, name = "Allegro", albumArtist = "Ines Varga", album = "Sonatas").copy(genres = listOf("Classical"), work = "Sonata No. 3", movementNumber = 1),
            createSong(id = 2, name = "Adagio", albumArtist = "Ines Varga", album = "Sonatas").copy(genres = listOf("Classical"), work = "Sonata No. 3", movementNumber = 2),
        )
        queueOperations.queueStateFlow.value = queueOf(movements, current = 0)

        viewModel.startSleepTimerAtEndOfWork()
        viewModel.uiState.value.player.sleepTimerActive shouldBe true
        viewModel.uiState.value.player.sleepTimerAtEndOfWork shouldBe true
        viewModel.sleepTimerRemaining().first() shouldBe 0

        viewModel.startSleepTimer(durationMs = 5_000, playToEnd = false)
        viewModel.uiState.value.player.sleepTimerAtEndOfWork shouldBe false

        viewModel.startSleepTimerAtEndOfWork()
        viewModel.stopSleepTimer()
        viewModel.uiState.value.player.sleepTimerActive shouldBe false
        viewModel.uiState.value.player.sleepTimerAtEndOfWork shouldBe false
    }

    @Test
    fun `a new view model shows an end of work sleep timer already running`() = runTest {
        val sleepTimer = sleepTimer()
        val movements = listOf(
            createSong(id = 1, name = "Allegro", albumArtist = "Ines Varga", album = "Sonatas").copy(genres = listOf("Classical"), work = "Sonata No. 3", movementNumber = 1),
            createSong(id = 2, name = "Adagio", albumArtist = "Ines Varga", album = "Sonatas").copy(genres = listOf("Classical"), work = "Sonata No. 3", movementNumber = 2),
        )
        queueOperations.queueStateFlow.value = queueOf(movements, current = 0)
        sleepTimer.startTimerAtEndOfWork()

        val viewModel = viewModel(sleepTimer = sleepTimer)

        viewModel.uiState.value.player.sleepTimerActive shouldBe true
        viewModel.uiState.value.player.sleepTimerAtEndOfWork shouldBe true
    }

    @Test
    fun `a sleep timer going off clears the running state`() = runTest {
        val viewModel = viewModel()
        queueOperations.queueStateFlow.value = queueOf(songs("One"))

        viewModel.startSleepTimer(durationMs = 3_000, playToEnd = false)
        advanceTimeBy(4_500)
        viewModel.uiState.value.player.sleepTimerActive shouldBe false
    }

    @Test
    fun `a panel toggles open and shut - and showing another replaces it`() = runTest {
        val viewModel = viewModel()
        queueOperations.queueStateFlow.value = queueOf(songs("One"))
        viewModel.uiState.value.player.panel shouldBe null

        viewModel.togglePanel(NowPlayingPanel.SleepTimer)
        viewModel.uiState.value.player.panel shouldBe NowPlayingPanel.SleepTimer
        viewModel.togglePanel(NowPlayingPanel.PlaybackSound)
        viewModel.uiState.value.player.panel shouldBe NowPlayingPanel.PlaybackSound
        viewModel.togglePanel(NowPlayingPanel.PlaybackSound)
        viewModel.uiState.value.player.panel shouldBe null
        viewModel.showPanel(NowPlayingPanel.Queue)
        viewModel.uiState.value.player.panel shouldBe NowPlayingPanel.Queue
        viewModel.showPanel(null)
        viewModel.uiState.value.player.panel shouldBe null
    }

    @Test
    fun `the open panel is saved - so it survives process death`() = runTest {
        val handle = SavedStateHandle()
        viewModel(handle).showPanel(NowPlayingPanel.Queue)

        val restored = viewModel(SavedStateHandle(mapOf(PlayerViewModel.PANEL_KEY to handle.get<NowPlayingPanel>(PlayerViewModel.PANEL_KEY))))
        queueOperations.queueStateFlow.value = queueOf(songs("One"))
        restored.uiState.value.player.panel shouldBe NowPlayingPanel.Queue
    }

    @Test
    fun `a gated server song is reported as a skip event`() = runTest {
        val viewModel = viewModel()

        gatedSongs.emit(createSong(name = "Remote Song"))

        viewModel.uiState.value.events.map { it.value } shouldBe listOf(PlayerUiEvent.ServerSongSkipped("Remote Song"))
    }

    @Test
    fun `an emptied queue shows no panel`() = runTest {
        val viewModel = viewModel()
        queueOperations.queueStateFlow.value = queueOf(songs("One"))
        viewModel.showPanel(NowPlayingPanel.SleepTimer)

        queueOperations.queueStateFlow.value = QueueState.Empty.copy(isRestored = true)
        viewModel.uiState.value.player.panel shouldBe null
    }

    private fun remoteSong(id: Long) = createSong(id = id, name = "Remote $id", mediaProvider = MediaProviderType.Plex)

    @Test
    fun `a song whose server can't be reached says so and holds the seek bar`() = runTest {
        val viewModel = viewModel()
        val song = remoteSong(1)
        queueOperations.queueStateFlow.value = queueOf(listOf(song))

        playbackOperations.loadFailure.value = SongLoadFailure(uid = 1, song = song, serverUnreachable = true)

        viewModel.uiState.value.player.loadFailure shouldBe LoadFailure.ServerUnreachable(MediaProviderType.Plex)
    }

    @Test
    fun `a song whose server refused it says so`() = runTest {
        val viewModel = viewModel()
        val song = remoteSong(1)
        queueOperations.queueStateFlow.value = queueOf(listOf(song))

        playbackOperations.loadFailure.value = SongLoadFailure(uid = 1, song = song, serverUnreachable = false, refused = true)

        viewModel.uiState.value.player.loadFailure shouldBe LoadFailure.Refused(MediaProviderType.Plex)
    }

    @Test
    fun `any other failure says the song can't be played`() = runTest {
        val viewModel = viewModel()
        val song = remoteSong(1)
        queueOperations.queueStateFlow.value = queueOf(listOf(song))

        playbackOperations.loadFailure.value = SongLoadFailure(uid = 1, song = song, serverUnreachable = false)

        viewModel.uiState.value.player.loadFailure shouldBe LoadFailure.CantPlay
    }

    @Test
    fun `a song whose folder access was lost says so rather than that it can't be played`() = runTest {
        val viewModel = viewModel()
        val song = createSong(id = 1, name = "Local")
        queueOperations.queueStateFlow.value = queueOf(listOf(song))

        playbackOperations.loadFailure.value = SongLoadFailure(uid = 1, song = song, serverUnreachable = false, folderAccessLost = true)

        viewModel.uiState.value.player.loadFailure shouldBe LoadFailure.FolderAccessLost
    }

    @Test
    fun `a song the app may not read says music access is needed`() = runTest {
        val viewModel = viewModel()
        val song = createSong(id = 1, name = "Local")
        queueOperations.queueStateFlow.value = queueOf(listOf(song))

        playbackOperations.loadFailure.value = SongLoadFailure(uid = 1, song = song, serverUnreachable = false, musicAccessLost = true)

        viewModel.uiState.value.player.loadFailure shouldBe LoadFailure.MusicAccessLost
    }

    @Test
    fun `a song whose file is gone says it is missing`() = runTest {
        val viewModel = viewModel()
        val song = createSong(id = 1, name = "Local")
        queueOperations.queueStateFlow.value = queueOf(listOf(song))

        playbackOperations.loadFailure.value = SongLoadFailure(uid = 1, song = song, serverUnreachable = false, fileMissing = true)

        viewModel.uiState.value.player.loadFailure shouldBe LoadFailure.FileMissing
    }

    @Test
    fun `a missing file says a rescan is running until the scan ends`() = runTest {
        val viewModel = viewModel()
        val song = createSong(id = 1, name = "Local")
        queueOperations.queueStateFlow.value = queueOf(listOf(song))
        playbackOperations.loadFailure.value = SongLoadFailure(uid = 1, song = song, serverUnreachable = false, fileMissing = true)

        importState.setState(SongImportState.ImportProgress(MediaProviderType.Shuttle, message = null, progress = null))

        viewModel.uiState.value.player.loadFailure shouldBe LoadFailure.Rescanning

        importState.setState(importComplete())

        viewModel.uiState.value.player.loadFailure shouldBe LoadFailure.FileMissing
    }

    @Test
    fun `a server's import isn't a rescan of this device`() = runTest {
        val viewModel = viewModel()
        val song = createSong(id = 1, name = "Local")
        queueOperations.queueStateFlow.value = queueOf(listOf(song))
        playbackOperations.loadFailure.value = SongLoadFailure(uid = 1, song = song, serverUnreachable = false, fileMissing = true)

        importState.setState(SongImportState.ImportProgress(MediaProviderType.Plex, message = null, progress = null))

        viewModel.uiState.value.player.loadFailure shouldBe LoadFailure.FileMissing
    }

    @Test
    fun `rescanning for a missing file scans the library`() = runTest {
        val viewModel = viewModel()

        viewModel.rescanLibrary()

        mediaSources.scans shouldBe 1
    }

    @Test
    fun `a local song never blames a server`() = runTest {
        val viewModel = viewModel()
        val song = createSong(id = 1, name = "Local")
        queueOperations.queueStateFlow.value = queueOf(listOf(song))

        playbackOperations.loadFailure.value = SongLoadFailure(uid = 1, song = song, serverUnreachable = true)

        viewModel.uiState.value.player.loadFailure shouldBe LoadFailure.CantPlay
    }

    @Test
    fun `a failure from before the player was shown is shown`() = runTest {
        val song = remoteSong(1)
        queueOperations.queueStateFlow.value = queueOf(listOf(song))
        playbackOperations.loadFailure.value = SongLoadFailure(uid = 1, song = song, serverUnreachable = true)

        val viewModel = viewModel()

        viewModel.uiState.value.player.loadFailure shouldBe LoadFailure.ServerUnreachable(MediaProviderType.Plex)
    }

    @Test
    fun `the failure clears when the player clears it`() = runTest {
        val viewModel = viewModel()
        val song = remoteSong(1)
        queueOperations.queueStateFlow.value = queueOf(listOf(song))
        playbackOperations.loadFailure.value = SongLoadFailure(uid = 1, song = song, serverUnreachable = true)

        playbackOperations.loadFailure.value = null

        viewModel.uiState.value.player.loadFailure shouldBe null
    }
}
