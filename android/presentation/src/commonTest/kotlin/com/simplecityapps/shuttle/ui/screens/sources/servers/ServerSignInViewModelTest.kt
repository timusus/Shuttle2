package com.simplecityapps.shuttle.ui.screens.sources.servers

import com.simplecityapps.fakes.FakeLocalNetworkAccess
import com.simplecityapps.fakes.FakePinAuthentication
import com.simplecityapps.fakes.FakeQuickConnectAuthentication
import com.simplecityapps.fakes.FakeServerAuthentication
import com.simplecityapps.fakes.FakeServerDiscovery
import com.simplecityapps.fakes.FakeServerProbe
import com.simplecityapps.fakes.FakeSongDownloader
import com.simplecityapps.fakes.RecordingAnalytics
import com.simplecityapps.mediaprovider.server.AccountServer
import com.simplecityapps.mediaprovider.server.DiscoveredServer
import com.simplecityapps.mediaprovider.server.PlexAddressError
import com.simplecityapps.mediaprovider.server.ProbeVerdict
import com.simplecityapps.mediaprovider.server.QuickConnectPollState
import com.simplecityapps.mediaprovider.server.SavedServerLogin
import com.simplecityapps.mediaprovider.server.ServerLogin
import com.simplecityapps.mediaprovider.server.ServerRejectedToken
import com.simplecityapps.mediaprovider.server.ServerUnreachable
import com.simplecityapps.mediaprovider.server.TriedConnection
import com.simplecityapps.mediaprovider.server.TriedKind
import com.simplecityapps.shuttle.analytics.MonetisationAnalytics
import com.simplecityapps.shuttle.analytics.SignInFailureClassifier
import com.simplecityapps.shuttle.analytics.SignInFailureReason
import com.simplecityapps.shuttle.entitlement.ObserveServerStreamingNeedsPro
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import com.simplecityapps.shuttle.persistence.SecurePreferenceManager
import com.simplecityapps.shuttle.server.CustomHeader
import com.simplecityapps.shuttle.server.ServerConnection
import com.simplecityapps.shuttle.server.ServerConnectionStore
import com.simplecityapps.shuttle.server.ServerOrigin
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class ServerSignInViewModelTest {
    @BeforeTest
    fun setUp() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private val server = FakeServerAuthentication()
    private val probe = FakeServerProbe(MediaProviderType.Jellyfin)
    private val quickConnect = FakeQuickConnectAuthentication()
    private val plex = FakePinAuthentication()
    private val discovery = FakeServerDiscovery()
    private val localNetwork = FakeLocalNetworkAccess()
    private val analytics = RecordingAnalytics()
    private val songDownloader = FakeSongDownloader()
    private val needsPro = MutableStateFlow(false)
    private val connections = ServerConnectionStore(SecurePreferenceManager(InMemoryKeyValueStore()))

    /** [address] is typed over the saved or default one, unless it's null. */
    private fun TestScope.viewModel(
        type: MediaProviderType = MediaProviderType.Jellyfin,
        address: String? = "http://server:8096",
    ): ServerSignInViewModel {
        val servers = mapOf(type to server)
        val probe = probe.also { it.type = type }
        val quickConnects = mapOf(MediaProviderType.Jellyfin to quickConnect)
        val pins = mapOf(MediaProviderType.Plex to plex)
        val monetisation = MonetisationAnalytics(analytics)
        val classifyFailure = SignInFailureClassifier { SignInFailureReason.Other }
        return ServerSignInViewModel(
            type,
            ReadServerLogin(servers),
            SignInToServer(servers, monetisation, classifyFailure),
            servers,
            ObserveServerStreamingNeedsPro { needsPro },
            CheckQuickConnectAvailable(quickConnects),
            SignInWithQuickConnect(quickConnects, monetisation, classifyFailure),
            SignInWithPin(pins, monetisation, classifyFailure),
            ConnectToAccountServer(pins, monetisation, classifyFailure),
            ConnectToTypedAddress(pins, monetisation),
            FindServerAddress(mapOf(type to probe), monetisation),
            songDownloader,
            discovery,
            localNetwork,
            PrepareServerConnection(connections),
            connections,
        ).also { viewModel ->
            backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.uiState.collect {} }
            address?.let(viewModel::onAddressChange)
        }
    }

    private val ServerSignInViewModel.form get() = uiState.value.form

    private val ServerSignInViewModel.events get() = uiState.value.events.map { it.value }

    @Test
    fun `the headers typed are saved for the server before signing in and the form starts from them`() = runTest {
        val origin = ServerOrigin.of("server", 8096)
        server.onAuthenticate = { connections.connection(origin).headers shouldBe listOf(CustomHeader("X-Token", "t")) }
        val viewModel = viewModel()
        viewModel.onUsernameChange("sam")
        viewModel.onAddHeader()
        viewModel.onHeaderChange(0, "X-Token", "t")
        viewModel.onAddHeader()
        viewModel.onRemoveHeader(1)

        viewModel.onAuthenticate()

        server.authenticated.size shouldBe 1
        server.saved = SavedServerLogin("http://server:8096")
        viewModel(address = null).form.let {
            it.headers shouldBe listOf(CustomHeader("X-Token", "t"))
            it.showAdvanced shouldBe true
        }
    }

    @Test
    fun `a refused certificate offers to trust it and trusting it signs in again`() = runTest {
        val origin = ServerOrigin.of("server", 8096)
        server.failure = IllegalStateException("Couldn't connect securely")
        server.onAuthenticate = { if (!connections.acceptRefusedCertificate(origin, "ab:cd")) Unit else server.failure = null }
        val viewModel = viewModel()
        viewModel.onUsernameChange("sam")

        viewModel.onAuthenticate()

        val step = uiStateStep(viewModel) as ServerSignInStep.UntrustedCertificate
        step.displayedFingerprint shouldBe "AB:CD"
        step.error shouldBe SignInError.Other("Couldn't connect securely")

        viewModel.onTrustCertificate()

        connections.connection(origin).trustedCertificate shouldBe "ABCD"
        server.authenticated.size shouldBe 2
        uiStateStep(viewModel) shouldBe ServerSignInStep.Connected
    }

    @Test
    fun `a certificate refused during discovery can be trusted and the server is found again and signed in`() = runTest {
        val origin = ServerOrigin.of("nas", 8920)
        probe.otherwise = ProbeVerdict.NoAnswer
        probe.onProbe = { address ->
            if (address == "https://nas:8920") {
                val trusted = connections.acceptRefusedCertificate(origin, "ab:cd")
                probe.answers[address] = if (trusted) ProbeVerdict.Found(MediaProviderType.Jellyfin, "Home", "10.9") else ProbeVerdict.TlsFailed("ab:cd")
            }
        }
        val viewModel = viewModel(address = "nas")
        viewModel.onUsernameChange("sam")

        viewModel.onAuthenticate()

        val step = uiStateStep(viewModel) as ServerSignInStep.UntrustedCertificate
        step.displayedFingerprint shouldBe "AB:CD"
        step.error shouldBe SignInError.InsecureConnection
        server.authenticated shouldBe emptyList()

        viewModel.onTrustCertificate()

        server.authenticated.map { it.address } shouldBe listOf("https://nas:8920")
        uiStateStep(viewModel) shouldBe ServerSignInStep.Connected
    }

    @Test
    fun `a failure with no refused certificate is shown as it is`() = runTest {
        server.failure = IllegalStateException("Wrong password")
        val viewModel = viewModel()
        viewModel.onUsernameChange("sam")

        viewModel.onAuthenticate()

        uiStateStep(viewModel) shouldBe ServerSignInStep.Failed(SignInError.Other("Wrong password"))
    }

    @Test
    fun `an address tried and moved on from keeps no headers or trusted certificate`() = runTest {
        val first = ServerOrigin.of("server", 8096)
        server.failure = IllegalStateException("Couldn't connect securely")
        val viewModel = viewModel()
        viewModel.onUsernameChange("sam")
        viewModel.onAddHeader()
        viewModel.onHeaderChange(0, "X-Token", "t")
        viewModel.onAuthenticate()
        connections.trustCertificate(first, "ab:cd")
        viewModel.onRetry()

        server.failure = null
        viewModel.onAddressChange("http://other:8096")
        viewModel.onAuthenticate()

        uiStateStep(viewModel) shouldBe ServerSignInStep.Connected
        connections.connection(first) shouldBe ServerConnection.None
        connections.connection(ServerOrigin.of("other", 8096)).headers shouldBe listOf(CustomHeader("X-Token", "t"))
    }

    @Test
    fun `signing in to another server forgets the headers and certificate of the one it replaced`() = runTest {
        val old = ServerOrigin.of("old", 8096)
        server.saved = SavedServerLogin("http://old:8096")
        connections.setHeaders(old, listOf(CustomHeader("X-Token", "old")))
        connections.trustCertificate(old, "ab:cd")
        val viewModel = viewModel()
        viewModel.onUsernameChange("sam")

        viewModel.onAuthenticate()

        connections.connection(old) shouldBe ServerConnection.None
    }

    @Test
    fun `leaving after a failed sign-in keeps only the saved address's headers`() = runTest {
        val old = ServerOrigin.of("old", 8096)
        server.saved = SavedServerLogin("http://old:8096")
        connections.setHeaders(old, listOf(CustomHeader("X-Token", "old")))
        server.failure = IllegalStateException("Wrong password")
        val viewModel = viewModel()
        viewModel.onUsernameChange("sam")
        viewModel.onAddHeader()
        viewModel.onHeaderChange(0, "X-Token", "new")
        viewModel.onAuthenticate()

        viewModel.onLeave()

        connections.connection(old) shouldBe ServerConnection.None
        connections.connection(ServerOrigin.of("server", 8096)).headers shouldBe listOf(CustomHeader("X-Token", "new"))
    }

    private fun uiStateStep(viewModel: ServerSignInViewModel) = viewModel.uiState.value.step

    @Test
    fun `the form starts from the saved login and a saved password can't be revealed`() = runTest {
        server.saved = SavedServerLogin("http://server:8096", "sam", "secret")

        val form = viewModel().form

        form shouldBe ServerSignInForm(address = "http://server:8096", username = "sam", password = "secret", passwordRevealable = false)
    }

    @Test
    fun `with nothing saved - the address starts empty and the password can be revealed`() = runTest {
        viewModel(address = null).form shouldBe ServerSignInForm(address = "")
    }

    @Test
    fun `a bare host signs in at the URL found for it and shows it in the form`() = runTest {
        probe.otherwise = ProbeVerdict.NoAnswer
        probe.answers["http://nas:8096"] = ProbeVerdict.Found(MediaProviderType.Jellyfin, "Home", "10.9")
        val viewModel = viewModel(address = "nas")
        viewModel.onUsernameChange("sam")

        viewModel.onAuthenticate()

        server.authenticated.single().address shouldBe "http://nas:8096"
        server.saved.address shouldBe "http://nas:8096"
        viewModel.form.address shouldBe "http://nas:8096"
        uiStateStep(viewModel) shouldBe ServerSignInStep.Connected
    }

    @Test
    fun `custom headers are kept from unencrypted URLs that were not typed - on a retry too`() = runTest {
        val sent = mutableMapOf<String, List<CustomHeader>>()
        val record = { address: String -> sent[address] = connections.connection(ServerOrigin.parse(address)!!).headers }
        probe.otherwise = ProbeVerdict.NoAnswer
        probe.answers["http://nas:8096"] = ProbeVerdict.Found(MediaProviderType.Jellyfin, "Home", "10.9")
        probe.onProbe = record
        quickConnect.onEnabledCheck = record
        server.failure = IllegalStateException("Wrong password")
        server.onAuthenticate = { record(it.address) }
        val viewModel = viewModel(address = null)
        viewModel.onUsernameChange("sam")
        viewModel.onAddHeader()
        viewModel.onHeaderChange(0, "X-Token", "t")
        viewModel.onAddressChange("nas")
        advanceTimeBy(501)
        val token = listOf(CustomHeader("X-Token", "t"))
        val expected = mapOf("https://nas:8920" to token, "https://nas" to token, "http://nas:8096" to emptyList(), "http://nas" to emptyList())
        sent shouldBe expected

        sent.clear()
        viewModel.onAuthenticate()
        sent shouldBe expected

        sent.clear()
        viewModel.onRetry()
        viewModel.onAuthenticate()
        sent shouldBe mapOf("http://nas:8096" to emptyList())
    }

    @Test
    fun `custom headers go to the unencrypted origin that was typed`() = runTest {
        val sent = mutableMapOf<String, List<CustomHeader>>()
        probe.otherwise = ProbeVerdict.NoAnswer
        probe.onProbe = { sent[it] = connections.connection(ServerOrigin.parse(it)!!).headers }
        val viewModel = viewModel(address = "http://nas")
        viewModel.onUsernameChange("sam")
        viewModel.onAddHeader()
        viewModel.onHeaderChange(0, "X-Token", "t")

        viewModel.onAuthenticate()

        sent shouldBe mapOf("http://nas:8096" to emptyList(), "http://nas" to listOf(CustomHeader("X-Token", "t")))
    }

    @Test
    fun `an https proxy that needs the headers is found from a host and port`() = runTest {
        probe.otherwise = ProbeVerdict.NoAnswer
        val sent = mutableMapOf<String, List<CustomHeader>>()
        probe.onProbe = { address ->
            sent[address] = connections.connection(ServerOrigin.parse(address)!!).headers
            if (address == "https://nas:8443" && sent.getValue(address).isNotEmpty()) {
                probe.answers[address] = ProbeVerdict.Found(MediaProviderType.Jellyfin, "Home", "10.9")
            }
        }
        val viewModel = viewModel(address = "nas:8443")
        viewModel.onUsernameChange("sam")
        viewModel.onAddHeader()
        viewModel.onHeaderChange(0, "X-Token", "t")

        viewModel.onAuthenticate()

        server.authenticated.map { it.address } shouldBe listOf("https://nas:8443")
        sent.getValue("http://nas:8443") shouldBe emptyList()
        connections.connection(ServerOrigin.of("nas", 8443)).headers shouldBe listOf(CustomHeader("X-Token", "t"))
    }

    @Test
    fun `a saved https login retyped as a host and port and not found keeps its headers`() = runTest {
        val origin = ServerOrigin.of("nas", 8443)
        server.saved = SavedServerLogin("https://nas:8443")
        connections.setHeaders(origin, listOf(CustomHeader("X-Token", "t")))
        probe.otherwise = ProbeVerdict.NoAnswer
        val viewModel = viewModel(address = "nas:8443")
        viewModel.onUsernameChange("sam")
        advanceTimeBy(501)

        viewModel.onAuthenticate()

        uiStateStep(viewModel) shouldBe ServerSignInStep.Failed(SignInError.NoAnswer)
        connections.connection(origin).headers shouldBe listOf(CustomHeader("X-Token", "t"))
    }

    @Test
    fun `a certificate refused over https for a host and port can still be trusted`() = runTest {
        val origin = ServerOrigin.of("nas", 8443)
        probe.otherwise = ProbeVerdict.NoAnswer
        probe.onProbe = { address ->
            if (address == "https://nas:8443") {
                connections.acceptRefusedCertificate(origin, "ab:cd")
                probe.answers[address] = ProbeVerdict.TlsFailed("ab:cd")
            }
        }
        val viewModel = viewModel(address = "nas:8443")
        viewModel.onUsernameChange("sam")

        viewModel.onAuthenticate()

        (uiStateStep(viewModel) as ServerSignInStep.UntrustedCertificate).displayedFingerprint shouldBe "AB:CD"
    }

    private fun TestScope.publicHttpViewModel(address: String = "http://music.example.com"): ServerSignInViewModel = viewModel(address = null).also {
        it.onUsernameChange("sam")
        it.onPasswordChange("secret")
        it.onAddHeader()
        it.onHeaderChange(0, "X-Token", "t")
        it.onAddressChange(address)
    }

    private val publicOrigin = ServerOrigin.of("music.example.com", 80)

    @Test
    fun `http to a public server warns before anything secret is sent`() = runTest {
        val probed = mutableListOf<String>()
        probe.onProbe = { probed += it }
        val viewModel = publicHttpViewModel()

        viewModel.onAuthenticate()

        uiStateStep(viewModel) shouldBe ServerSignInStep.UnencryptedAddress(publicOrigin)
        probed shouldBe emptyList()
        server.authenticated shouldBe emptyList()
        connections.connection(publicOrigin).headers shouldBe emptyList()
    }

    @Test
    fun `continuing past the warning signs in and another address is warned about again`() = runTest {
        server.failure = IllegalStateException("Wrong password")
        val viewModel = publicHttpViewModel()
        viewModel.onAuthenticate()

        viewModel.onContinueUnencrypted()

        server.authenticated.map { it.address } shouldBe listOf("http://music.example.com")
        connections.connection(publicOrigin).headers shouldBe listOf(CustomHeader("X-Token", "t"))
        uiStateStep(viewModel) shouldBe ServerSignInStep.Failed(SignInError.Other("Wrong password"))

        viewModel.onRetry()
        viewModel.onAuthenticate()
        server.authenticated.size shouldBe 2

        viewModel.onRetry()
        viewModel.onAddressChange("http://other.example.com")
        viewModel.onAuthenticate()
        uiStateStep(viewModel) shouldBe ServerSignInStep.UnencryptedAddress(ServerOrigin.of("other.example.com", 80))
        server.authenticated.size shouldBe 2
    }

    @Test
    fun `cancelling the warning returns to the form as it was`() = runTest {
        val viewModel = publicHttpViewModel()
        val form = viewModel.form
        viewModel.onAuthenticate()

        viewModel.onRetry()

        uiStateStep(viewModel) shouldBe ServerSignInStep.Form
        viewModel.form shouldBe form
        server.authenticated shouldBe emptyList()
    }

    @Test
    fun `local and loopback and https addresses sign in without a warning`() = runTest {
        listOf("http://nas:8096", "http://192.168.1.2:8096", "http://localhost:8096", "http://127.0.0.1:8096", "http://[::1]:8096", "https://music.example.com", "music.example.com").forEach { address ->
            val viewModel = publicHttpViewModel(address)

            viewModel.onAuthenticate()

            uiStateStep(viewModel) shouldBe ServerSignInStep.Connected
        }
    }

    @Test
    fun `a saved public http server gets its headers checked without a warning`() = runTest {
        server.saved = SavedServerLogin("http://music.example.com")
        connections.setHeaders(publicOrigin, listOf(CustomHeader("X-Token", "t")))
        var sent: List<CustomHeader>? = null
        quickConnect.onEnabledCheck = { sent = connections.connection(publicOrigin).headers }
        val viewModel = viewModel(address = null)

        advanceTimeBy(501)

        sent shouldBe listOf(CustomHeader("X-Token", "t"))
        uiStateStep(viewModel) shouldBe ServerSignInStep.Form
    }

    @Test
    fun `the background Quick Connect check of a public http address sends no headers and shows no step`() = runTest {
        var sent: List<CustomHeader>? = null
        quickConnect.onEnabledCheck = { sent = connections.connection(publicOrigin).headers }
        val viewModel = publicHttpViewModel()

        advanceTimeBy(501)

        sent shouldBe emptyList()
        uiStateStep(viewModel) shouldBe ServerSignInStep.Form
    }

    @Test
    fun `Quick Connect over http to a public server warns before asking for a code`() = runTest {
        val viewModel = publicHttpViewModel()

        viewModel.onUseQuickConnect()

        uiStateStep(viewModel) shouldBe ServerSignInStep.UnencryptedAddress(publicOrigin)

        viewModel.onContinueUnencrypted()

        uiStateStep(viewModel).shouldBeInstanceOf<ServerSignInStep.AwaitingCode>()
        viewModel.onCancelQuickConnect()
    }

    @Test
    fun `another kind of server offers the switch and is sent no credentials`() = runTest {
        probe.otherwise = ProbeVerdict.Found(MediaProviderType.Emby, "Home", "4.8")
        val viewModel = viewModel(address = "nas")
        viewModel.onUsernameChange("sam")

        viewModel.onAuthenticate()

        uiStateStep(viewModel) shouldBe ServerSignInStep.Failed(SignInError.OtherServerType(MediaProviderType.Emby))
        viewModel.form.address shouldBe "nas"
        server.authenticated shouldBe emptyList()
    }

    @Test
    fun `nothing answering keeps the form with the error and sends no credentials`() = runTest {
        probe.otherwise = ProbeVerdict.NoAnswer
        val viewModel = viewModel(address = "nas")
        viewModel.onUsernameChange("sam")

        viewModel.onAuthenticate()

        uiStateStep(viewModel) shouldBe ServerSignInStep.Failed(SignInError.NoAnswer)
        viewModel.form.username shouldBe "sam"
        server.authenticated shouldBe emptyList()
    }

    @Test
    fun `Quick Connect asks for no code where no server was found`() = runTest {
        probe.otherwise = ProbeVerdict.NotAMediaServer
        val viewModel = viewModel(address = "nas")

        viewModel.onUseQuickConnect()

        uiStateStep(viewModel) shouldBe ServerSignInStep.Failed(SignInError.NotAMediaServer(MediaProviderType.Jellyfin))
    }

    @Test
    fun `clearing a saved password lets it be revealed again`() = runTest {
        server.saved = SavedServerLogin(password = "secret")
        val viewModel = viewModel()

        viewModel.onPasswordChange("secre")
        viewModel.form.passwordRevealable shouldBe false

        viewModel.onPasswordChange("")
        viewModel.form.passwordRevealable shouldBe true
    }

    @Test
    fun `Jellyfin and Emby need an address and a username - not a password`() = runTest {
        val viewModel = viewModel(MediaProviderType.Emby)
        viewModel.onAddressChange("")

        viewModel.onAuthenticate()

        viewModel.form.missing shouldBe setOf(ServerSignInField.Address, ServerSignInField.Username)
        viewModel.uiState.value.step shouldBe ServerSignInStep.Form
        server.authenticated shouldBe emptyList()
    }

    @Test
    fun `Plex signs in with a PIN - opens its page - then connects to the account's only server`() = runTest {
        plex.approveAfterChecks = 1
        val viewModel = viewModel(MediaProviderType.Plex)
        viewModel.uiState.value.signsInWithPin shouldBe true

        viewModel.onAuthenticate()

        viewModel.uiState.value.step shouldBe ServerSignInStep.AwaitingPin("ABCD", plex.pin.authUrl, "https://plex.tv/link", 900)
        viewModel.events shouldBe listOf(ServerSignInEvent.OpenUrl(plex.pin.authUrl))
        server.authenticated shouldBe emptyList()

        advanceTimeBy(4_001)
        runCurrent()
        viewModel.uiState.value.step shouldBe ServerSignInStep.Connected
        plex.connected.map { it.id } shouldBe listOf("home")
        songDownloader.removedAll shouldBe listOf(MediaProviderType.Plex)
        analytics.names shouldBe listOf("server_connected")

        advanceTimeBy(1_001)
        viewModel.events shouldBe listOf(ServerSignInEvent.OpenUrl(plex.pin.authUrl), ServerSignInEvent.Connected, ServerSignInEvent.Finished)
    }

    @Test
    fun `Plex with several servers lists them to choose from`() = runTest {
        plex.servers = listOf(FakePinAuthentication.server("home", "Home"), FakePinAuthentication.server("friend", "Friend's", owned = false))
        plex.signedInTo = "friend"
        val viewModel = viewModel(MediaProviderType.Plex)

        viewModel.onAuthenticate()
        advanceTimeBy(2_001)
        runCurrent()
        viewModel.uiState.value.step shouldBe ServerSignInStep.ChoosingServer(
            listOf(ServerChoice("home", "Home", owned = true), ServerChoice("friend", "Friend's", owned = false)),
        )

        viewModel.onChooseServer("friend")
        runCurrent()

        viewModel.uiState.value.step shouldBe ServerSignInStep.Connected
        plex.connected.map { it.id } shouldBe listOf("friend")
        songDownloader.removedAll shouldBe emptyList()
    }

    @Test
    fun `a Plex server that can't be reached shows why - and retry goes back to the start`() = runTest {
        plex.connectFailure = IllegalStateException("Couldn't reach Home.")
        val viewModel = viewModel(MediaProviderType.Plex)

        viewModel.onAuthenticate()
        advanceTimeBy(2_001)
        runCurrent()
        viewModel.uiState.value.step shouldBe ServerSignInStep.Failed(SignInError.Other("Couldn't reach Home."))

        viewModel.onRetry()
        viewModel.uiState.value.step shouldBe ServerSignInStep.Form
    }

    @Test
    fun `a Plex server that rejects the token says to ask its owner`() = runTest {
        plex.connectFailure = ServerRejectedToken("Home")
        val viewModel = viewModel(MediaProviderType.Plex)
        viewModel.onAuthenticate()
        advanceTimeBy(2_001)
        runCurrent()

        viewModel.uiState.value.step shouldBe ServerSignInStep.Failed(SignInError.TokenRejected("Home"))
    }

    private val tried = listOf(TriedConnection(TriedKind.Local, "192.168.1.20"), TriedConnection(TriedKind.Relay, null))

    private suspend fun TestScope.unreachableViewModel(): ServerSignInViewModel {
        plex.connectFailure = ServerUnreachable("Home", tried)
        val viewModel = viewModel(MediaProviderType.Plex)
        viewModel.onAuthenticate()
        advanceTimeBy(2_001)
        runCurrent()
        return viewModel
    }

    @Test
    fun `a Plex server that can't be reached offers what was tried and a typed address`() = runTest {
        val viewModel = unreachableViewModel()

        viewModel.uiState.value.step shouldBe ServerSignInStep.ServerUnreachable(
            server = ServerChoice("home", "Home", owned = true),
            tried = tried,
            canChooseAnother = false,
        )
        viewModel.form.address shouldBe ""
        analytics.names shouldBe listOf("sign_in_failed")
    }

    @Test
    fun `Retry connects with the held token and asks for no new PIN`() = runTest {
        val viewModel = unreachableViewModel()
        val checks = plex.checkCount
        plex.connectFailure = null

        viewModel.onRetryConnect()
        runCurrent()

        viewModel.uiState.value.step shouldBe ServerSignInStep.Connected
        plex.connected.map { it.id } shouldBe listOf("home")
        plex.checkCount shouldBe checks
        plex.serversRequestedWith shouldBe listOf(FakePinAuthentication.ACCOUNT_TOKEN)
    }

    @Test
    fun `a typed address that answers finishes the sign-in`() = runTest {
        val viewModel = unreachableViewModel()

        viewModel.onAddressChange("192.168.1.20")
        viewModel.onConnectToAddress()
        runCurrent()

        plex.connectedAt shouldBe listOf("http://192.168.1.20:32400")
        viewModel.uiState.value.step shouldBe ServerSignInStep.Connected
    }

    @Test
    fun `a typed address that fails says why and keeps the step`() = runTest {
        val viewModel = unreachableViewModel()
        plex.connectAtFailure = PlexAddressError.NotAccepted
        viewModel.onAddressChange("192.168.1.20")

        viewModel.onConnectToAddress()
        runCurrent()

        val step = viewModel.uiState.value.step as ServerSignInStep.ServerUnreachable
        step.addressError shouldBe PlexAddressError.NotAccepted
        step.checking shouldBe false
        viewModel.form.address shouldBe "192.168.1.20"
    }

    @Test
    fun `an address that can't be parsed is refused before any request`() = runTest {
        val viewModel = unreachableViewModel()
        viewModel.onAddressChange("not an address:abc")

        viewModel.onConnectToAddress()

        (viewModel.uiState.value.step as ServerSignInStep.ServerUnreachable).addressError shouldBe PlexAddressError.Invalid
        plex.connectedAt shouldBe emptyList()
    }

    @Test
    fun `http to an address outside the home network is refused before any request`() = runTest {
        val viewModel = unreachableViewModel()
        viewModel.onAddressChange("http://203.0.113.9")

        viewModel.onConnectToAddress()

        (viewModel.uiState.value.step as ServerSignInStep.ServerUnreachable).addressError shouldBe PlexAddressError.Unencrypted
        plex.connectedAt shouldBe emptyList()
    }

    @Test
    fun `connecting to the chosen server names it`() = runTest {
        plex.servers = listOf(FakePinAuthentication.server("home", "Home"), FakePinAuthentication.server("friend", "Friend's", owned = false))
        plex.connectPending = CompletableDeferred()
        val viewModel = viewModel(MediaProviderType.Plex)
        viewModel.onAuthenticate()
        advanceTimeBy(2_001)
        runCurrent()

        viewModel.onChooseServer("friend")
        runCurrent()

        viewModel.uiState.value.step shouldBe ServerSignInStep.Authenticating
        viewModel.uiState.value.connectingTo shouldBe "Friend's"
    }

    @Test
    fun `with several servers the unreachable step goes back to the list`() = runTest {
        plex.servers = listOf(FakePinAuthentication.server("home", "Home"), FakePinAuthentication.server("friend", "Friend's", owned = false))
        plex.connectFailure = ServerUnreachable("Friend's", tried)
        val viewModel = viewModel(MediaProviderType.Plex)
        viewModel.onAuthenticate()
        advanceTimeBy(2_001)
        runCurrent()
        viewModel.onChooseServer("friend")
        runCurrent()
        (viewModel.uiState.value.step as ServerSignInStep.ServerUnreachable).canChooseAnother shouldBe true

        viewModel.onBackToServers()

        viewModel.uiState.value.step shouldBe ServerSignInStep.ChoosingServer(
            listOf(ServerChoice("home", "Home", owned = true), ServerChoice("friend", "Friend's", owned = false)),
        )
    }

    @Test
    fun `with one server Cancel on the unreachable step starts over`() = runTest {
        val viewModel = unreachableViewModel()

        viewModel.onBackToServers()

        viewModel.uiState.value.step shouldBe ServerSignInStep.Form
    }

    @Test
    fun `cancelling the Plex PIN stops the polling`() = runTest {
        plex.approveAfterChecks = null
        val viewModel = viewModel(MediaProviderType.Plex)
        viewModel.onAuthenticate()
        advanceTimeBy(4_001)
        val checks = plex.checkCount

        viewModel.onCancelPin()
        advanceTimeBy(60_000)

        plex.checkCount shouldBe checks
        viewModel.uiState.value.step shouldBe ServerSignInStep.Form
    }

    @Test
    fun `leaving the sign-in while its PIN shows stops the polling`() = runTest {
        plex.approveAfterChecks = null
        val viewModel = viewModel(MediaProviderType.Plex)
        viewModel.onAuthenticate()

        viewModel.onLeave()
        advanceTimeBy(60_000)

        plex.checkCount shouldBe 0
        viewModel.uiState.value.step shouldBe ServerSignInStep.Form
    }

    @Test
    fun `Subsonic needs the password but not a username - an API key signs in alone`() = runTest {
        val viewModel = viewModel(MediaProviderType.Subsonic)

        viewModel.onAuthenticate()

        viewModel.form.missing shouldBe setOf(ServerSignInField.Password)
        viewModel.uiState.value.acceptsApiKey shouldBe true
        server.authenticated shouldBe emptyList()
    }

    @Test
    fun `typing into a missing field clears its error`() = runTest {
        val viewModel = viewModel()
        viewModel.onAddressChange("")
        viewModel.onAuthenticate()

        viewModel.onAddressChange("h")

        viewModel.form.missing shouldBe setOf(ServerSignInField.Username)
    }

    @Test
    fun `turning off remember password forgets the saved login`() = runTest {
        val viewModel = viewModel()

        viewModel.onRememberPasswordChange(false)

        viewModel.form.rememberPassword shouldBe false
        server.forgotten shouldBe 1
    }

    @Test
    fun `a sign-in shows its progress - reports the connection - then finishes a second later`() = runTest {
        server.pending = CompletableDeferred()
        val viewModel = viewModel(MediaProviderType.Emby)
        viewModel.onAddressChange("http://emby:8096")
        viewModel.onUsernameChange("sam")
        viewModel.onPasswordChange("secret")

        viewModel.onAuthenticate()
        viewModel.uiState.value.step shouldBe ServerSignInStep.Authenticating

        server.pending?.complete(Unit)
        runCurrent()
        viewModel.uiState.value.step shouldBe ServerSignInStep.Connected
        server.authenticated shouldBe listOf(ServerLogin("http://emby:8096", "sam", "secret"))
        server.remembered shouldBe ServerLogin("http://emby:8096", "sam", "secret")
        analytics.names shouldBe listOf("server_connected")
        viewModel.events shouldBe listOf(ServerSignInEvent.Connected)

        advanceTimeBy(1_001)
        viewModel.events shouldBe listOf(ServerSignInEvent.Connected, ServerSignInEvent.Finished)

        viewModel.onEventHandled(viewModel.uiState.value.events.first().id)
        viewModel.events shouldBe listOf(ServerSignInEvent.Finished)
    }

    @Test
    fun `signing in to the saved server again keeps its downloads`() = runTest {
        server.saved = SavedServerLogin("http://server:8096", "Sam", "secret")
        val viewModel = viewModel()
        viewModel.onUsernameChange("sam")

        viewModel.onAuthenticate()

        viewModel.uiState.value.step shouldBe ServerSignInStep.Connected
        songDownloader.removedAll shouldBe emptyList()
    }

    @Test
    fun `signing in to a different address or as a different user removes the old server's downloads`() = runTest {
        server.saved = SavedServerLogin("http://server:8096", "sam", "secret")
        viewModel(address = "http://other:8096").onAuthenticate()
        songDownloader.removedAll shouldBe listOf(MediaProviderType.Jellyfin)

        server.saved = SavedServerLogin("http://server:8096", "sam", "secret")
        val asAnotherUser = viewModel()
        asAnotherUser.onUsernameChange("alex")
        asAnotherUser.onAuthenticate()
        songDownloader.removedAll shouldBe listOf(MediaProviderType.Jellyfin, MediaProviderType.Jellyfin)
    }

    @Test
    fun `with no saved username - signing in to the saved address keeps its downloads`() = runTest {
        server.saved = SavedServerLogin("http://server:8096")
        val viewModel = viewModel()
        viewModel.onUsernameChange("sam")

        viewModel.onAuthenticate()

        viewModel.uiState.value.step shouldBe ServerSignInStep.Connected
        songDownloader.removedAll shouldBe emptyList()
    }

    @Test
    fun `turning off remember password then signing in to the same server keeps its downloads`() = runTest {
        server.saved = SavedServerLogin("http://server:8096", "sam", "secret")
        val viewModel = viewModel()
        viewModel.onRememberPasswordChange(false)

        viewModel.onAuthenticate()

        viewModel.uiState.value.step shouldBe ServerSignInStep.Connected
        songDownloader.removedAll shouldBe emptyList()
    }

    @Test
    fun `a failed sign-in to a mistyped address - then the saved server - keeps its downloads`() = runTest {
        server.saved = SavedServerLogin("http://server:8096", "sam", "secret")
        val viewModel = viewModel(address = "http://sever:8096")
        server.failure = IllegalStateException("no")
        viewModel.onAuthenticate()
        viewModel.onRetry()

        server.failure = null
        viewModel.onAddressChange("http://server:8096")
        viewModel.onAuthenticate()

        viewModel.uiState.value.step shouldBe ServerSignInStep.Connected
        songDownloader.removedAll shouldBe emptyList()
    }

    @Test
    fun `a failed sign-in to another server - then a successful one to it - removes the old server's downloads`() = runTest {
        server.saved = SavedServerLogin("http://server:8096", "sam", "secret")
        val viewModel = viewModel(address = "http://other:8096")
        server.failure = IllegalStateException("no")
        viewModel.onAuthenticate()
        viewModel.onRetry()

        server.failure = null
        viewModel.onAuthenticate()

        viewModel.uiState.value.step shouldBe ServerSignInStep.Connected
        songDownloader.removedAll shouldBe listOf(MediaProviderType.Jellyfin)
    }

    @Test
    fun `the saved server typed with another case - scheme or trailing slash keeps its downloads`() = runTest {
        server.saved = SavedServerLogin("http://Server.local:8096/jellyfin/", "sam", "secret")

        viewModel(address = "https://server.LOCAL:8096/jellyfin").onAuthenticate()

        songDownloader.removedAll shouldBe emptyList()
    }

    @Test
    fun `a bare host found on another port and scheme keeps the downloads and Quick Connect keeps the username`() = runTest {
        server.saved = SavedServerLogin("http://server:8096", "sam", "secret")
        probe.otherwise = ProbeVerdict.NoAnswer
        probe.answers["https://server:8920"] = ProbeVerdict.Found(MediaProviderType.Jellyfin, "Home", "10.9")
        quickConnect.pollState = QuickConnectPollState.Authenticated
        val viewModel = viewModel(address = "server")

        viewModel.onUseQuickConnect()
        advanceTimeBy(5_001)
        runCurrent()

        songDownloader.removedAll shouldBe emptyList()
        // Another user after it still counts, so the saved username survived
        viewModel(address = "server").let {
            it.onUsernameChange("alex")
            it.onAuthenticate()
        }
        songDownloader.removedAll shouldBe listOf(MediaProviderType.Jellyfin)
    }

    @Test
    fun `addresses name the same server when their hosts match whatever the case - scheme - port or path`() {
        isSameServerHost("http://Server:8096", "https://server:8920/") shouldBe true
        isSameServerHost("server", "http://server:8096/jellyfin") shouldBe true
        isSameServerHost("http://[FE80::1]:8096", "https://[fe80::1]") shouldBe true

        isSameServerHost("http://server:8096", "http://other:8096") shouldBe false
        isSameServerHost("http://", "http://") shouldBe false
    }

    @Test
    fun `a failed sign-in to a different server keeps the downloads`() = runTest {
        server.saved = SavedServerLogin("http://server:8096", "sam", "secret")
        server.failure = IllegalStateException("no")

        viewModel(address = "http://other:8096").onAuthenticate()

        songDownloader.removedAll shouldBe emptyList()
    }

    @Test
    fun `Quick Connect to a different address removes the old server's downloads - to the same one keeps them`() = runTest {
        server.saved = SavedServerLogin("http://server:8096", "sam", "secret")
        quickConnect.pollState = QuickConnectPollState.Authenticated

        viewModel().onUseQuickConnect()
        advanceTimeBy(5_001)
        runCurrent()
        songDownloader.removedAll shouldBe emptyList()

        viewModel(address = "http://other:8096").onUseQuickConnect()
        advanceTimeBy(5_001)
        runCurrent()
        songDownloader.removedAll shouldBe listOf(MediaProviderType.Jellyfin)
    }

    @Test
    fun `Jellyfin and Emby sign in with the address and username and password`() = runTest {
        val viewModel = viewModel()
        viewModel.onUsernameChange("sam")

        viewModel.onAuthenticate()
        runCurrent()

        server.authenticated shouldBe listOf(ServerLogin("http://server:8096", "sam", ""))
    }

    @Test
    fun `a failed sign-in shows why - and Retry returns to the form as it was`() = runTest {
        server.failure = Exception("The server could not be reached.")
        val viewModel = viewModel()
        viewModel.onUsernameChange("sam")

        viewModel.onAuthenticate()
        runCurrent()
        viewModel.uiState.value.step shouldBe ServerSignInStep.Failed(SignInError.Other("The server could not be reached."))
        viewModel.events shouldBe emptyList()

        viewModel.onRetry()
        viewModel.uiState.value.step shouldBe ServerSignInStep.Form
        viewModel.form.username shouldBe "sam"
    }

    @Test
    fun `Authenticate does nothing while a sign-in is under way`() = runTest {
        server.pending = CompletableDeferred()
        val viewModel = viewModel()
        viewModel.onUsernameChange("sam")

        viewModel.onAuthenticate()
        viewModel.onAuthenticate()

        server.authenticated.size shouldBe 1
    }

    @Test
    fun `a Free user is shown the streaming disclosure`() = runTest {
        needsPro.value = true
        viewModel().uiState.value.showProDisclosure shouldBe true
    }

    @Test
    fun `a Trial or Pro user isn't shown the disclosure`() = runTest {
        needsPro.value = false
        viewModel().uiState.value.showProDisclosure shouldBe false
    }

    @Test
    fun `Quick Connect is unavailable for a type with no binding`() = runTest {
        val viewModel = viewModel(MediaProviderType.Plex)
        advanceTimeBy(501)
        runCurrent()
        viewModel.uiState.value.quickConnect shouldBe null
    }

    @Test
    fun `the server's Quick Connect availability appears after a short debounce`() = runTest {
        quickConnect.enabled = true
        val viewModel = viewModel()

        viewModel.uiState.value.quickConnect shouldBe null

        advanceTimeBy(501)
        runCurrent()
        viewModel.uiState.value.quickConnect shouldBe QuickConnectAvailability.Available
    }

    @Test
    fun `an offered Quick Connect stays while the address is being typed`() = runTest {
        quickConnect.enabled = true
        val viewModel = viewModel()
        advanceTimeBy(501)
        runCurrent()

        quickConnect.enabled = false
        viewModel.onAddressChange("http://ser")
        advanceTimeBy(400)
        viewModel.onAddressChange("http://serv")
        advanceTimeBy(400)
        runCurrent()
        viewModel.uiState.value.quickConnect shouldBe QuickConnectAvailability.Available

        advanceTimeBy(101)
        runCurrent()
        viewModel.uiState.value.quickConnect shouldBe QuickConnectAvailability.TurnedOff
    }

    @Test
    fun `the turned off reason goes as soon as the address changes`() = runTest {
        quickConnect.enabled = false
        val viewModel = viewModel()
        advanceTimeBy(501)
        runCurrent()
        viewModel.uiState.value.quickConnect shouldBe QuickConnectAvailability.TurnedOff

        viewModel.onAddressChange("http://other:8096")
        runCurrent()

        viewModel.uiState.value.quickConnect shouldBe null
    }

    @Test
    fun `the no answer reason goes as soon as the address changes`() = runTest {
        quickConnect.enabled = null
        val viewModel = viewModel()
        advanceTimeBy(501)
        runCurrent()
        viewModel.uiState.value.quickConnect shouldBe QuickConnectAvailability.NoAnswer

        viewModel.onAddressChange("http://other:8096")
        runCurrent()

        viewModel.uiState.value.quickConnect shouldBe null
    }

    @Test
    fun `filling in a header checks Quick Connect again`() = runTest {
        quickConnect.enabled = null
        val viewModel = viewModel()
        advanceTimeBy(501)
        runCurrent()
        viewModel.uiState.value.quickConnect shouldBe QuickConnectAvailability.NoAnswer

        quickConnect.enabled = true
        viewModel.onAddHeader()
        advanceTimeBy(501)
        runCurrent()
        quickConnect.enabledChecks shouldBe 1

        viewModel.onHeaderChange(0, "CF-Access-Client-Id", "id")
        advanceTimeBy(501)
        runCurrent()
        viewModel.uiState.value.quickConnect shouldBe QuickConnectAvailability.Available
    }

    @Test
    fun `editing a header of the signed-in server without signing in keeps the stored one`() = runTest {
        val origin = ServerOrigin.of("server", 8096)
        server.saved = SavedServerLogin("http://server:8096")
        connections.setHeaders(origin, listOf(CustomHeader("X-Token", "t")))
        val viewModel = viewModel(address = null)
        advanceTimeBy(501)
        runCurrent()

        viewModel.onHeaderChange(0, "X-Token", "half")
        advanceTimeBy(501)
        runCurrent()
        quickConnect.enabledChecks shouldBe 2
        viewModel.onLeave()

        connections.connection(origin).headers shouldBe listOf(CustomHeader("X-Token", "t"))
    }

    @Test
    fun `Quick Connect shows the code - then connects and finishes as a sign-in does`() = runTest {
        quickConnect.pollState = QuickConnectPollState.Authenticated
        val viewModel = viewModel()

        viewModel.onUseQuickConnect()
        viewModel.uiState.value.step shouldBe ServerSignInStep.AwaitingCode("123456")

        advanceTimeBy(5_001)
        runCurrent()
        viewModel.uiState.value.step shouldBe ServerSignInStep.Connected
        analytics.names shouldBe listOf("server_connected")
        viewModel.events shouldBe listOf(ServerSignInEvent.Connected)

        advanceTimeBy(1_001)
        viewModel.events shouldBe listOf(ServerSignInEvent.Connected, ServerSignInEvent.Finished)
    }

    @Test
    fun `Quick Connect does nothing while the form isn't showing`() = runTest {
        val viewModel = viewModel()
        viewModel.onAuthenticate()

        viewModel.onUseQuickConnect()

        quickConnect.authenticated shouldBe emptyList()
    }

    @Test
    fun `a second tap while Quick Connect is initiating doesn't start a second attempt`() = runTest {
        quickConnect.initiatePending = CompletableDeferred()
        val viewModel = viewModel()

        viewModel.onUseQuickConnect()
        viewModel.onUseQuickConnect()
        quickConnect.initiatePending?.complete(Unit)
        runCurrent()

        quickConnect.initiateCallCount shouldBe 1
        viewModel.uiState.value.step shouldBe ServerSignInStep.AwaitingCode("123456")
    }

    @Test
    fun `denial fails - and cancelling mid-poll returns to the form without authenticating`() = runTest {
        quickConnect.pending = CompletableDeferred()
        val viewModel = viewModel()

        viewModel.onUseQuickConnect()
        viewModel.uiState.value.step shouldBe ServerSignInStep.AwaitingCode("123456")

        viewModel.onCancelQuickConnect()

        viewModel.uiState.value.step shouldBe ServerSignInStep.Form
        quickConnect.authenticated shouldBe emptyList()
    }

    @Test
    fun `cancelling Quick Connect stops the polling`() = runTest {
        val viewModel = viewModel()
        viewModel.onUseQuickConnect()
        advanceTimeBy(10_001)
        val polls = quickConnect.pollCount

        viewModel.onCancelQuickConnect()
        advanceTimeBy(60_000)

        quickConnect.pollCount shouldBe polls
    }

    @Test
    fun `leaving the sign-in while its code shows stops the polling and returns to the form`() = runTest {
        val viewModel = viewModel()
        viewModel.onUseQuickConnect()
        advanceTimeBy(10_001)
        val polls = quickConnect.pollCount

        viewModel.onLeave()
        advanceTimeBy(60_000)

        quickConnect.pollCount shouldBe polls
        viewModel.uiState.value.step shouldBe ServerSignInStep.Form
    }

    @Test
    fun `leaving a connected sign-in lets it finish`() = runTest {
        quickConnect.pollState = QuickConnectPollState.Authenticated
        val viewModel = viewModel()
        viewModel.onUseQuickConnect()
        advanceTimeBy(5_001)
        runCurrent()

        viewModel.onLeave()
        advanceTimeBy(1_001)

        viewModel.uiState.value.step shouldBe ServerSignInStep.Connected
        viewModel.events shouldBe listOf(ServerSignInEvent.Connected, ServerSignInEvent.Finished)
    }

    @Test
    fun `servers found on the local network are offered as addresses - all but the one typed`() = runTest {
        val livingRoom = DiscoveredServer("Living Room", "http://192.168.1.10:8096")
        val nas = DiscoveredServer("NAS", "http://192.168.1.11:8096")
        discovery.servers = listOf(livingRoom, nas)

        val viewModel = viewModel(MediaProviderType.Emby, address = null)

        discovery.searched shouldBe listOf(MediaProviderType.Emby)
        viewModel.uiState.value.addressSuggestions shouldBe listOf(livingRoom, nas)

        viewModel.onAddressChange("http://192.168.1.10:8096/")
        viewModel.uiState.value.addressSuggestions shouldBe listOf(nas)
    }

    private fun ServerSignInViewModel.answerLocalNetwork(granted: Boolean) {
        localNetwork.granted = granted
        onLocalNetworkResult(granted)
    }

    @Test
    fun `with the permission needed - discovery waits for it and runs once it's granted`() = runTest {
        localNetwork.enforced = true
        discovery.servers = listOf(DiscoveredServer("NAS", "http://192.168.1.11:8096"))

        val viewModel = viewModel(MediaProviderType.Jellyfin, address = null)

        viewModel.uiState.value.localNetworkRequested shouldBe true
        discovery.searched shouldBe emptyList()

        viewModel.answerLocalNetwork(granted = true)

        viewModel.uiState.value.localNetworkRequested shouldBe false
        discovery.searched shouldBe listOf(MediaProviderType.Jellyfin)
    }

    @Test
    fun `refusing the permission leaves discovery off`() = runTest {
        localNetwork.enforced = true
        val viewModel = viewModel(MediaProviderType.Emby, address = null)

        viewModel.answerLocalNetwork(granted = false)

        discovery.searched shouldBe emptyList()
        viewModel.uiState.value.localNetworkRequested shouldBe false
    }

    @Test
    fun `Plex and Subsonic never ask to search the network`() = runTest {
        localNetwork.enforced = true

        viewModel(MediaProviderType.Plex, address = null).uiState.value.localNetworkRequested shouldBe false
        viewModel(MediaProviderType.Subsonic, address = null).uiState.value.localNetworkRequested shouldBe false
    }

    @Test
    fun `the Quick Connect probe of a LAN address waits for the permission`() = runTest {
        localNetwork.enforced = true
        quickConnect.enabled = true
        val viewModel = viewModel(address = "http://192.168.1.10:8096")
        viewModel.answerLocalNetwork(granted = true) // the search for servers asked first

        advanceTimeBy(501)
        runCurrent()
        viewModel.uiState.value.quickConnect shouldBe QuickConnectAvailability.Available
    }

    @Test
    fun `the Quick Connect probe is held while the permission is unanswered and dropped when it is refused`() = runTest {
        localNetwork.enforced = true
        quickConnect.enabled = true
        val viewModel = viewModel(address = "http://192.168.1.10:8096")

        advanceTimeBy(501)
        runCurrent()
        viewModel.uiState.value.quickConnect shouldBe null
        quickConnect.enabledChecks shouldBe 0

        viewModel.answerLocalNetwork(granted = false)
        advanceTimeBy(501)
        runCurrent()
        viewModel.uiState.value.quickConnect shouldBe QuickConnectAvailability.NoAnswer
        quickConnect.enabledChecks shouldBe 0
    }

    @Test
    fun `a public address needs no permission`() = runTest {
        localNetwork.enforced = true
        quickConnect.enabled = true
        val viewModel = viewModel(MediaProviderType.Subsonic, address = "https://music.example.com")

        viewModel.uiState.value.localNetworkRequested shouldBe false
        viewModel.onUsernameChange("tim")
        viewModel.onPasswordChange("pw")
        viewModel.onAuthenticate()
        runCurrent()

        viewModel.uiState.value.step shouldBe ServerSignInStep.Connected
    }

    @Test
    fun `signing in to a LAN address waits for the permission - refusal shows the explanation and Retry asks again`() = runTest {
        localNetwork.enforced = true
        val viewModel = viewModel(MediaProviderType.Subsonic, address = "http://192.168.1.10:4533")
        viewModel.onUsernameChange("tim")
        viewModel.onPasswordChange("pw")

        viewModel.onAuthenticate()
        runCurrent()
        viewModel.uiState.value.localNetworkRequested shouldBe true
        server.authenticated shouldBe emptyList()

        viewModel.answerLocalNetwork(granted = false)
        runCurrent()
        viewModel.uiState.value.step shouldBe ServerSignInStep.Failed(SignInError.LocalNetworkDenied)
        server.authenticated shouldBe emptyList()

        viewModel.onRetry()
        viewModel.onAuthenticate()
        runCurrent()
        viewModel.uiState.value.localNetworkRequested shouldBe true

        viewModel.answerLocalNetwork(granted = true)
        runCurrent()
        server.authenticated.map { it.username } shouldBe listOf("tim")
        viewModel.uiState.value.step shouldBe ServerSignInStep.Connected
    }

    @Test
    fun `Quick Connect to a LAN address waits for the permission and Retry asks again`() = runTest {
        localNetwork.enforced = true
        quickConnect.pollState = QuickConnectPollState.Authenticated
        val viewModel = viewModel(address = "http://192.168.1.10:8096")
        viewModel.onLocalNetworkResult(granted = true) // the search for servers asked first

        viewModel.onUseQuickConnect()
        runCurrent()
        viewModel.uiState.value.localNetworkRequested shouldBe true
        quickConnect.initiateCallCount shouldBe 0

        viewModel.answerLocalNetwork(granted = false)
        runCurrent()
        viewModel.uiState.value.step shouldBe ServerSignInStep.Failed(SignInError.LocalNetworkDenied)

        viewModel.onRetry()
        viewModel.onUseQuickConnect()
        runCurrent()
        viewModel.answerLocalNetwork(granted = true)
        runCurrent()
        quickConnect.initiateCallCount shouldBe 1
    }

    @Test
    fun `signing in after Quick Connect was refused the permission uses the password`() = runTest {
        localNetwork.enforced = true
        val viewModel = viewModel(address = "http://192.168.1.10:8096")
        viewModel.onLocalNetworkResult(granted = true) // the search for servers asked first
        viewModel.onUseQuickConnect()
        runCurrent()
        viewModel.answerLocalNetwork(granted = false)
        runCurrent()

        viewModel.onUsernameChange("tim")
        viewModel.onPasswordChange("pw")
        // What the Sign in button does after a failure
        viewModel.onRetry()
        viewModel.onAuthenticate()
        runCurrent()
        viewModel.answerLocalNetwork(granted = true)
        runCurrent()

        server.authenticated.map { it.username } shouldBe listOf("tim")
        quickConnect.initiateCallCount shouldBe 0
    }

    @Test
    fun `Plex asks before probing a LAN connection and Retry asks again`() = runTest {
        localNetwork.enforced = true
        plex.servers = listOf(
            AccountServer("home", "Home", owned = true, accessToken = "t", connections = listOf(com.simplecityapps.mediaprovider.server.ServerConnection("http://192.168.1.5:32400"))),
        )
        val viewModel = viewModel(MediaProviderType.Plex)

        viewModel.onAuthenticate()
        advanceTimeBy(2_001)
        runCurrent()
        viewModel.uiState.value.localNetworkRequested shouldBe true
        plex.connected shouldBe emptyList()

        viewModel.answerLocalNetwork(granted = false)
        runCurrent()
        viewModel.uiState.value.step shouldBe ServerSignInStep.Failed(SignInError.LocalNetworkDenied)

        viewModel.onRetry()
        runCurrent()
        viewModel.uiState.value.localNetworkRequested shouldBe true

        viewModel.answerLocalNetwork(granted = true)
        runCurrent()
        plex.connected.map { it.id } shouldBe listOf("home")
    }

    @Test
    fun `Plex asks for a plex direct connection flagged local though its URI looks public`() = runTest {
        localNetwork.enforced = true
        plex.servers = listOf(
            AccountServer(
                "home",
                "Home",
                owned = true,
                accessToken = "t",
                connections = listOf(
                    com.simplecityapps.mediaprovider.server.ServerConnection("https://abc.plex.direct:32400", local = true),
                ),
            ),
        )
        val viewModel = viewModel(MediaProviderType.Plex)

        viewModel.onAuthenticate()
        advanceTimeBy(2_001)
        runCurrent()

        viewModel.uiState.value.localNetworkRequested shouldBe true
        plex.connected shouldBe emptyList()
    }

    private val lanAndRemote = AccountServer(
        "home",
        "Home",
        owned = true,
        accessToken = "t",
        connections = listOf(
            com.simplecityapps.mediaprovider.server.ServerConnection("https://abc.plex.direct:32400", local = true),
            com.simplecityapps.mediaprovider.server.ServerConnection("https://def.plex.direct:32400", address = "203.0.113.5"),
        ),
    )

    @Test
    fun `Plex connects over a remote connection after local network access is refused`() = runTest {
        localNetwork.enforced = true
        plex.servers = listOf(lanAndRemote)
        val viewModel = viewModel(MediaProviderType.Plex)

        viewModel.onAuthenticate()
        advanceTimeBy(2_001)
        runCurrent()
        viewModel.uiState.value.localNetworkRequested shouldBe true
        viewModel.answerLocalNetwork(granted = false)
        runCurrent()

        viewModel.uiState.value.step shouldBe ServerSignInStep.Connected
    }

    @Test
    fun `Plex explains the refused permission when the remote connections do not answer either`() = runTest {
        localNetwork.enforced = true
        plex.servers = listOf(lanAndRemote)
        plex.connectFailure = ServerUnreachable("Home", emptyList())
        val viewModel = viewModel(MediaProviderType.Plex)

        viewModel.onAuthenticate()
        advanceTimeBy(2_001)
        runCurrent()
        viewModel.answerLocalNetwork(granted = false)
        runCurrent()
        viewModel.uiState.value.step shouldBe ServerSignInStep.Failed(SignInError.LocalNetworkDenied)

        plex.connectFailure = null
        viewModel.onRetry()
        runCurrent()
        viewModel.uiState.value.localNetworkRequested shouldBe true
        viewModel.answerLocalNetwork(granted = true)
        runCurrent()
        viewModel.uiState.value.step shouldBe ServerSignInStep.Connected
    }

    @Test
    fun `an answer with no request outstanding is ignored`() = runTest {
        localNetwork.enforced = true
        val viewModel = viewModel(MediaProviderType.Subsonic, address = "http://192.168.1.10:4533")
        viewModel.onUsernameChange("tim")
        viewModel.onPasswordChange("pw")
        viewModel.onLocalNetworkResult(granted = false) // redelivered by a dialog from before the screen was recreated

        viewModel.onAuthenticate()
        runCurrent()

        viewModel.uiState.value.localNetworkRequested shouldBe true
        viewModel.uiState.value.step shouldBe ServerSignInStep.Authenticating
    }

    @Test
    fun `after a refusal the Quick Connect probe does not ask again until Retry - granting then starts discovery`() = runTest {
        localNetwork.enforced = true
        quickConnect.enabled = true
        discovery.servers = listOf(DiscoveredServer("NAS", "http://192.168.1.11:8096"))
        val viewModel = viewModel(address = null)
        viewModel.answerLocalNetwork(granted = false) // the search for servers asked first
        discovery.searched shouldBe emptyList()

        viewModel.onAddressChange("http://192.168.1.10:8096")
        advanceTimeBy(501)
        runCurrent()
        viewModel.onAddressChange("http://192.168.1.12:8096")
        advanceTimeBy(501)
        runCurrent()
        viewModel.uiState.value.localNetworkRequested shouldBe false
        quickConnect.enabledChecks shouldBe 0

        viewModel.onUsernameChange("tim")
        viewModel.onPasswordChange("pw")
        viewModel.onAuthenticate()
        runCurrent()
        viewModel.uiState.value.localNetworkRequested shouldBe false
        viewModel.uiState.value.step shouldBe ServerSignInStep.Failed(SignInError.LocalNetworkDenied)

        viewModel.onRetry()
        viewModel.onAuthenticate()
        runCurrent()
        viewModel.uiState.value.localNetworkRequested shouldBe true
        viewModel.answerLocalNetwork(granted = true)
        runCurrent()
        discovery.searched shouldBe listOf(MediaProviderType.Jellyfin)
    }

    @Test
    fun `Plex with only remote connections never asks`() = runTest {
        localNetwork.enforced = true
        val viewModel = viewModel(MediaProviderType.Plex)

        viewModel.onAuthenticate()
        advanceTimeBy(2_001)
        runCurrent()

        viewModel.uiState.value.localNetworkRequested shouldBe false
        plex.connected.map { it.id } shouldBe listOf("home")
    }
}
