package com.simplecityapps.shuttle.ui.screens.sources

import com.simplecityapps.createSong
import com.simplecityapps.fakes.FakeLocalNetworkAccess
import com.simplecityapps.fakes.FakeMediaSources
import com.simplecityapps.fakes.FakeOfflineSongs
import com.simplecityapps.fakes.FakeScannerFolderStore
import com.simplecityapps.fakes.FakeServerAuthentication
import com.simplecityapps.fakes.FakeSongImportStateProvider
import com.simplecityapps.fakes.FakeSongRepository
import com.simplecityapps.mediaprovider.Progress
import com.simplecityapps.mediaprovider.SongImportState
import com.simplecityapps.mediaprovider.server.SavedServerLogin
import com.simplecityapps.shuttle.entitlement.ObserveAddServerResumes
import com.simplecityapps.shuttle.entitlement.ObserveServerStreamingNeedsPro
import com.simplecityapps.shuttle.entitlement.TryAddServer
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import com.simplecityapps.shuttle.persistence.SecurePreferenceManager
import com.simplecityapps.shuttle.persistence.SourceReachability
import com.simplecityapps.shuttle.persistence.SourceStateStore
import com.simplecityapps.shuttle.server.ServerConnectionStore
import com.simplecityapps.shuttle.settings.SettingsStore
import com.simplecityapps.shuttle.ui.actions.ObserveSongs
import com.simplecityapps.shuttle.ui.screens.sources.servers.ForgetServer
import com.simplecityapps.shuttle.ui.screens.sources.servers.ReadServerAccount
import com.simplecityapps.shuttle.ui.screens.sources.servers.ServerNeedsLocalNetwork
import io.kotest.matchers.shouldBe
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class SourcesViewModelTest {
    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private val folderStore = FakeScannerFolderStore()
    private val importState = FakeSongImportStateProvider()
    private val preferences = SourceStateStore(InMemoryKeyValueStore())
    private val songs = FakeSongRepository()

    /** The paywall gate's answer: whether another server may be added before Pro. */
    private val needsPro = MutableStateFlow(false)
    private var serverAllowed = true
    private val addAttempts = mutableListOf<MediaProviderType?>()
    private val addResumes = MutableSharedFlow<MediaProviderType>()

    private val emby = FakeServerAuthentication(SavedServerLogin("http://emby:8096", "tim", "secret"))
    private val network = FakeLocalNetworkAccess()

    private val settings = SourcesSettings(SettingsStore(InMemoryKeyValueStore()))

    @Test
    fun `missing music access is unknown until reported then shows as not requested`() = runTest {
        val viewModel = viewModel(FakeMediaSources(MediaProviderType.Shuttle))
        viewModel.uiState.value.musicAccess shouldBe null

        viewModel.onAccessChecked(granted = false, showRationale = false)

        viewModel.uiState.value.musicAccess shouldBe MusicAccess.NotRequested
    }

    @Test
    fun `access refused for good shows once the prompt is no longer offered`() = runTest {
        val viewModel = viewModel(FakeMediaSources(MediaProviderType.Shuttle))

        viewModel.onAccessResult(granted = false, showRationale = false)

        viewModel.uiState.value.musicAccess shouldBe MusicAccess.PermanentlyDenied
    }

    @Test
    fun `access granted on return from settings shows as granted`() = runTest {
        val viewModel = viewModel(FakeMediaSources(MediaProviderType.Shuttle))
        viewModel.onAccessResult(granted = false, showRationale = false)

        viewModel.onAccessChecked(granted = true, showRationale = false)

        viewModel.uiState.value.musicAccess shouldBe MusicAccess.Granted
    }

    private fun TestScope.viewModel(mediaSources: FakeMediaSources) = SourcesViewModel(
        MusicAccessCoordinator(ObserveSongs(songs, FakeOfflineSongs().filter), importState, mediaSources, settings, CoroutineScope(UnconfinedTestDispatcher(testScheduler))),
        mediaSources,
        folderStore,
        importState,
        TryAddServer { type ->
            addAttempts += type
            serverAllowed
        },
        ObserveServerStreamingNeedsPro { needsPro },
        ObserveAddServerResumes { addResumes },
        ConnectServer(mediaSources),
        preferences,
        ForgetServer(mapOf(MediaProviderType.Emby to emby), preferences, ServerConnectionStore(SecurePreferenceManager(InMemoryKeyValueStore()))),
        ReadServerAccount(mapOf(MediaProviderType.Emby to emby)),
        ObserveSongCounts(songs),
        ObserveSourceReachability(preferences),
        ObserveSourceUpdated(preferences),
        ObserveListingShortfalls(preferences),
        ObserveDeviceSkippedFiles(preferences),
        ClearSkippedFiles(preferences),
        ServerNeedsLocalNetwork(mapOf(MediaProviderType.Emby to emby), network),
    ).also { viewModel ->
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }
    }

    @Test
    fun `a LAN server is flagged until local network access is granted`() = runTest {
        emby.saved = SavedServerLogin("http://192.168.1.2:8096")
        network.enforced = true
        val viewModel = viewModel(FakeMediaSources(MediaProviderType.Emby))
        fun flagged() = viewModel.uiState.value.servers.filter { it.needsLocalNetwork }.map { it.type }

        flagged() shouldBe listOf(MediaProviderType.Emby)

        network.granted = true
        viewModel.onResume()

        flagged() shouldBe emptyList()
    }

    @Test
    fun `this device and connected servers show as on`() = runTest {
        val viewModel = viewModel(FakeMediaSources(MediaProviderType.Shuttle, MediaProviderType.Plex))

        viewModel.uiState.value.thisDevice shouldBe true
        viewModel.uiState.value.usesAndroidProvider shouldBe false
        viewModel.uiState.value.servers.filter { it.connected }.map { it.type } shouldBe listOf(MediaProviderType.Plex)
    }

    @Test
    fun `the servers are unloaded until the sources report - then loaded`() = runTest {
        SourcesUiState().loaded shouldBe false
        viewModel(FakeMediaSources(MediaProviderType.Plex)).uiState.value.loaded shouldBe true
    }

    @Test
    fun `the Android provider is flagged - since folder choices don't apply to it`() = runTest {
        viewModel(FakeMediaSources(MediaProviderType.MediaStore)).uiState.value.usesAndroidProvider shouldBe true
    }

    @Test
    fun `adding a server is flagged as Pro until the user has Pro`() = runTest {
        val viewModel = viewModel(FakeMediaSources())
        backgroundScope.launch { viewModel.uiState.collect {} }

        viewModel.uiState.value.serverNeedsPro shouldBe false

        needsPro.value = true
        viewModel.uiState.value.serverNeedsPro shouldBe true
    }

    @Test
    fun `turning this device on enables the S2 scanner and scans`() = runTest {
        val mediaSources = FakeMediaSources()
        val viewModel = viewModel(mediaSources)

        viewModel.onThisDeviceChange(true)

        mediaSources.enabledTypes.value shouldBe listOf(MediaProviderType.Shuttle)
        mediaSources.scans shouldBe 1
        mediaSources.folderChangeScans shouldBe 0
    }

    @Test
    fun `turning this device off disables every local provider and keeps servers`() = runTest {
        val mediaSources = FakeMediaSources(MediaProviderType.Shuttle, MediaProviderType.MediaStore, MediaProviderType.Jellyfin)
        val viewModel = viewModel(mediaSources)

        viewModel.onThisDeviceChange(false)

        mediaSources.enabledTypes.value shouldBe listOf(MediaProviderType.Jellyfin)
        viewModel.uiState.value.thisDevice shouldBe false
    }

    @Test
    fun `resuming re-reads the folders - for a grant revoked while away`() = runTest {
        val viewModel = viewModel(FakeMediaSources(MediaProviderType.Shuttle))

        viewModel.onResume()

        folderStore.refreshes shouldBe 1
    }

    @Test
    fun `a connected server shows its saved account as user at host`() = runTest {
        val viewModel = viewModel(FakeMediaSources(MediaProviderType.Emby))

        viewModel.uiState.value.servers.first { it.type == MediaProviderType.Emby }.account shouldBe "tim@emby:8096"
    }

    @Test
    fun `a server that isn't connected shows no account`() = runTest {
        val viewModel = viewModel(FakeMediaSources())

        viewModel.uiState.value.servers.first { it.type == MediaProviderType.Emby }.account shouldBe null
    }

    @Test
    fun `a server sign-in enables it and scans - signing out disables it`() = runTest {
        val mediaSources = FakeMediaSources()
        val viewModel = viewModel(mediaSources)

        viewModel.onServerConnected(MediaProviderType.Emby)
        mediaSources.enabledTypes.value shouldBe listOf(MediaProviderType.Emby)
        mediaSources.scans shouldBe 1

        viewModel.onRemoveServer(MediaProviderType.Emby)
        mediaSources.enabledTypes.value shouldBe emptyList()
    }

    @Test
    fun `removing a server forgets its address and login`() = runTest {
        val mediaSources = FakeMediaSources()
        val viewModel = viewModel(mediaSources)
        viewModel.onServerConnected(MediaProviderType.Emby)

        viewModel.onRemoveServer(MediaProviderType.Emby)

        emby.savedLogin() shouldBe SavedServerLogin()
        emby.forgottenServer shouldBe 1
    }

    @Test
    fun `removing a server clears its stored reachability - updated time and listing shortfall`() = runTest {
        val viewModel = viewModel(FakeMediaSources(MediaProviderType.Emby, MediaProviderType.Plex))
        val at = Instant.fromEpochMilliseconds(1_000)
        for (source in listOf("Emby", "Plex")) {
            preferences.setSourceReachability(source, SourceReachability("Can't reach the server", at))
            preferences.setSourceUpdated(source, at)
            preferences.setListingShortfall(source, 3)
        }

        viewModel.onRemoveServer(MediaProviderType.Emby)

        preferences.sourceReachability("Emby") shouldBe null
        preferences.sourceUpdated("Emby") shouldBe null
        preferences.listingShortfall("Emby") shouldBe 0
        preferences.sourceReachability("Plex") shouldBe SourceReachability("Can't reach the server", at)
        preferences.sourceUpdated("Plex") shouldBe at
        preferences.listingShortfall("Plex") shouldBe 3
        viewModel.uiState.value.servers.first { it.type == MediaProviderType.Emby }.listingShortfall shouldBe 0
    }

    @Test
    fun `a server's listing shortfall shows - and goes when it's cleared`() = runTest {
        val viewModel = viewModel(FakeMediaSources(MediaProviderType.Jellyfin))

        viewModel.uiState.value.servers.first { it.type == MediaProviderType.Jellyfin }.listingShortfall shouldBe 0
        preferences.setListingShortfall("Jellyfin", 4)
        viewModel.uiState.value.servers.first { it.type == MediaProviderType.Jellyfin }.listingShortfall shouldBe 4
        preferences.setListingShortfall("Jellyfin", 0)
        viewModel.uiState.value.servers.first { it.type == MediaProviderType.Jellyfin }.listingShortfall shouldBe 0
    }

    @Test
    fun `files this device's import couldn't read show and a retry reads them again in a rescan`() = runTest {
        val mediaSources = FakeMediaSources(MediaProviderType.Shuttle)
        val viewModel = viewModel(mediaSources)
        preferences.quarantineTagRead("/music/a.flac|100|1000")

        viewModel.uiState.value.deviceSkippedFiles shouldBe 0
        preferences.setSkippedFiles("Shuttle", 2)
        viewModel.uiState.value.deviceSkippedFiles shouldBe 2

        viewModel.onRetrySkippedFiles()

        viewModel.uiState.value.deviceSkippedFiles shouldBe 0
        preferences.tagReadQuarantine() shouldBe emptySet()
        mediaSources.scans shouldBe 1
    }

    @Test
    fun `a failed scan surfaces its error - cleared by the next scan`() = runTest {
        val viewModel = viewModel(FakeMediaSources(MediaProviderType.Shuttle))

        importState.setState(SongImportState.ImportComplete(MediaProviderType.Shuttle, "Couldn't reach the server"))
        viewModel.uiState.value.scanError shouldBe "Couldn't reach the server"

        importState.setState(SongImportState.ImportProgress(MediaProviderType.Shuttle, null, null))
        viewModel.uiState.value.scanError shouldBe null
    }

    @Test
    fun `a server that couldn't be reached last session still shows as failed - until an import gets through`() = runTest {
        preferences.setSourceReachability("Jellyfin", SourceReachability("Can't reach the server", Instant.fromEpochMilliseconds(1_000)))
        val viewModel = viewModel(FakeMediaSources(MediaProviderType.Jellyfin))

        viewModel.uiState.value.servers.first { it.type == MediaProviderType.Jellyfin }.status shouldBe SourceStatus.Failed("Can't reach the server")
        viewModel.uiState.value.servers.first { it.type == MediaProviderType.Plex }.status shouldBe SourceStatus.Idle

        importState.setState(SongImportState.ImportComplete(MediaProviderType.Jellyfin, null))
        preferences.setSourceReachability("Jellyfin", SourceReachability(null, Instant.fromEpochMilliseconds(2_000)))
        viewModel.uiState.value.servers.first { it.type == MediaProviderType.Jellyfin }.status shouldBe SourceStatus.Idle
    }

    @Test
    fun `each source shows when its own import last completed`() = runTest {
        val viewModel = viewModel(FakeMediaSources(MediaProviderType.Shuttle, MediaProviderType.Jellyfin, MediaProviderType.Plex))
        val device = Instant.fromEpochMilliseconds(1_000)
        val jellyfin = Instant.fromEpochMilliseconds(2_000)
        viewModel.uiState.value.deviceUpdated shouldBe null
        viewModel.uiState.value.servers.map { it.updated } shouldBe listOf(null, null, null, null)

        preferences.setSourceUpdated("Shuttle", device)
        preferences.setSourceUpdated("Jellyfin", jellyfin)

        viewModel.uiState.value.deviceUpdated shouldBe device
        viewModel.uiState.value.servers.associate { it.type to it.updated } shouldBe mapOf(
            MediaProviderType.Jellyfin to jellyfin,
            MediaProviderType.Emby to null,
            MediaProviderType.Plex to null,
            MediaProviderType.Subsonic to null,
        )
    }

    @Test
    fun `last updated shows an import's end when it's saved after the import's last state`() = runTest {
        val viewModel = viewModel(FakeMediaSources(MediaProviderType.Jellyfin))
        viewModel.uiState.value.lastImport shouldBe null

        importState.setState(SongImportState.ImportProgress(MediaProviderType.Jellyfin, null, null))
        importState.setState(SongImportState.ImportComplete(MediaProviderType.Jellyfin, null))
        val finished = Instant.fromEpochMilliseconds(1_700_000_000_000)
        preferences.lastMediaImportDate = finished

        viewModel.uiState.value.lastImport shouldBe finished
    }

    @Test
    fun `a new server needs Pro once the trial is used up`() = runTest {
        val viewModel = viewModel(FakeMediaSources())

        viewModel.onAddServer(MediaProviderType.Plex) shouldBe true

        serverAllowed = false
        viewModel.onAddServer(MediaProviderType.Plex) shouldBe false
        addAttempts shouldBe listOf(MediaProviderType.Plex, MediaProviderType.Plex)
    }

    @Test
    fun `a resumed add opens the sign-in for the type it carries`() = runTest {
        val viewModel = viewModel(FakeMediaSources())
        val events = mutableListOf<SourcesEvent>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.events.collect { events += it } }

        addResumes.emit(MediaProviderType.Emby)

        events shouldBe listOf(SourcesEvent.OpenSignIn(MediaProviderType.Emby))
    }

    @Test
    fun `each source shows its own song count once the library loads`() = runTest {
        val viewModel = viewModel(FakeMediaSources(MediaProviderType.Shuttle, MediaProviderType.Jellyfin))
        viewModel.uiState.value.deviceSongs shouldBe null

        songs.setSongs(
            listOf(
                createSong(id = 1),
                createSong(id = 2),
                createSong(id = 3, mediaProvider = MediaProviderType.Jellyfin),
            ),
        )

        viewModel.uiState.value.deviceSongs shouldBe 2
        viewModel.uiState.value.servers.associate { it.type to it.songs } shouldBe
            mapOf(MediaProviderType.Jellyfin to 1, MediaProviderType.Emby to 0, MediaProviderType.Plex to 0, MediaProviderType.Subsonic to 0)
    }

    @Test
    fun `each source shows its own import - a server that fails while this device scans`() = runTest {
        val viewModel = viewModel(FakeMediaSources(MediaProviderType.Shuttle, MediaProviderType.Plex))

        importState.setState(SongImportState.ImportProgress(MediaProviderType.Shuttle, "Scanning", Progress(340, 1_000)))
        importState.setState(SongImportState.ImportComplete(MediaProviderType.Plex, "Couldn't reach the server"))

        viewModel.uiState.value.deviceStatus shouldBe SourceStatus.Importing(Progress(340, 1_000))
        viewModel.uiState.value.servers.first { it.type == MediaProviderType.Plex }.status shouldBe SourceStatus.Failed("Couldn't reach the server")

        importState.setState(SongImportState.ImportComplete(MediaProviderType.Shuttle, null))

        viewModel.uiState.value.deviceStatus shouldBe SourceStatus.Idle
    }
}
