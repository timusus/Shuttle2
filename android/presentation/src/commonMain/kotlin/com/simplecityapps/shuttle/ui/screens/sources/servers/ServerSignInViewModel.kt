package com.simplecityapps.shuttle.ui.screens.sources.servers

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.simplecityapps.mediaprovider.server.AccountServer
import com.simplecityapps.mediaprovider.server.DiscoveredServer
import com.simplecityapps.mediaprovider.server.ProbeVerdict
import com.simplecityapps.mediaprovider.server.SavedServerLogin
import com.simplecityapps.mediaprovider.server.ServerAuthentication
import com.simplecityapps.mediaprovider.server.ServerConnection
import com.simplecityapps.mediaprovider.server.ServerDiscovery
import com.simplecityapps.mediaprovider.server.ServerLogin
import com.simplecityapps.shuttle.analytics.SignInMethod
import com.simplecityapps.shuttle.entitlement.ObserveServerStreamingNeedsPro
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.server.CustomHeader
import com.simplecityapps.shuttle.server.ServerConnectionStore
import com.simplecityapps.shuttle.server.ServerOrigin
import com.simplecityapps.shuttle.ui.actions.SongDownloader
import com.simplecityapps.shuttle.ui.common.PendingEvents
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.ManualViewModelAssistedFactoryKey
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * A Jellyfin, Emby or Subsonic server's sign-in: the address and login, starting from the saved ones, then the
 * authentication's progress and outcome. Plex's is a plex.tv PIN instead, then a choice of the account's servers.
 * Signing in to a different server (another host or user) than the one signed in when the sign-in opened removes the
 * downloads of the old server's songs: their paths don't say which server they came from.
 */
@OptIn(ExperimentalCoroutinesApi::class, FlowPreview::class)
class ServerSignInViewModel @AssistedInject constructor(
    @Assisted private val type: MediaProviderType,
    private val readServerLogin: ReadServerLogin,
    private val signInToServer: SignInToServer,
    private val authentications: Map<MediaProviderType, ServerAuthentication>,
    observeServerStreamingNeedsPro: ObserveServerStreamingNeedsPro,
    checkQuickConnectAvailable: CheckQuickConnectAvailable,
    private val signInWithQuickConnect: SignInWithQuickConnect,
    private val signInWithPin: SignInWithPin,
    private val connectToAccountServer: ConnectToAccountServer,
    private val connectToTypedAddress: ConnectToTypedAddress,
    private val findServerAddress: FindServerAddress,
    private val songDownloader: SongDownloader,
    private val serverDiscovery: ServerDiscovery,
    private val localNetworkAccess: LocalNetworkAccess,
    prepareServerConnection: PrepareServerConnection,
    private val serverConnections: ServerConnectionStore,
) : ViewModel() {
    @AssistedFactory
    @ManualViewModelAssistedFactoryKey(Factory::class)
    @ContributesIntoMap(AppScope::class)
    interface Factory : ManualViewModelAssistedFactory {
        fun create(type: MediaProviderType): ServerSignInViewModel
    }

    /**
     * The server whose songs any downloads came from: the saved login as the sign-in opened, then each successful
     * sign-in. Read once up front, as every attempt saves its address before contacting the server, and turning off
     * remember password forgets the username.
     */
    private var signedInServer: SavedServerLogin = readServerLogin(type)

    private val form = MutableStateFlow(
        signedInServer.let { saved ->
            ServerSignInForm(
                // No scheme prefilled: a typed scheme limits which URLs are tried
                address = saved.address.orEmpty(),
                username = saved.username.orEmpty(),
                password = saved.password.orEmpty(),
                passwordRevealable = saved.password == null,
                headers = saved.address?.let { serverConnections.connection(it).headers }.orEmpty(),
            ).let { it.copy(showAdvanced = it.headers.isNotEmpty()) }
        },
    )
    private val step = MutableStateFlow<ServerSignInStep>(ServerSignInStep.Form)
    private val events = PendingEvents<ServerSignInEvent>()
    private val needsPro = observeServerStreamingNeedsPro()
    private val gate = LocalNetworkGate(localNetworkAccess, ::discoverOnce)

    /**
     * Resumes a Plex connection refused the local-network permission. A form sign-in has none: after [onRetry] the
     * screen runs whichever one the user tapped.
     */
    private var retryAfterLocalNetworkDenied: (() -> Unit)? = null
    private val searchesNetwork = type == MediaProviderType.Jellyfin || type == MediaProviderType.Emby
    private var discoveryStarted = false

    /** One search for a server at a time: each rewrites the headers stored for the origins it tries. */
    private val contacting = Mutex()

    /** What a Quick Connect check depends on: a row without a name sends nothing, so adding one changes no answer. */
    private fun ServerSignInForm.quickConnectCheck() = address to headers.filter { it.name.isNotBlank() }

    /** Each answer with the address it's for, which the form may have left since. */
    private val quickConnect = form
        .map { it.quickConnectCheck() }
        .distinctUntilChanged()
        .debounce(QUICK_CONNECT_CHECK_DEBOUNCE_MILLIS)
        .mapLatest { check ->
            val (address, headers) = check
            serverAddress(address)?.let { url ->
                // Only Jellyfin's probe reaches the server. A refused permission is a server that can't be reached
                val reachable = type != MediaProviderType.Jellyfin || gate.await(localNetworkAccess.needsRequest(url))
                if (!reachable) return@let QuickConnectAvailability.NoAnswer
                contacting.withLock {
                    // A sign-in that held the lock may have replaced the address: checking the old one would undo its headers
                    if (form.value.quickConnectCheck() != check) return@withLock null
                    checkQuickConnectAvailable(type, address) { urls ->
                        // Playback and sync use the signed-in server's stored headers, so only a sign-in replaces them
                        val signedIn = signedInServer.address?.let(ServerOrigin::parse)
                        connections.prepare(urls.filter { ServerOrigin.parse(it) != signedIn }, headers, typedFor(address))
                    }
                }
            }?.let { address to it }
        }
        .onStart { emit(null) }
    private val discoveredServers = MutableStateFlow(emptyList<DiscoveredServer>())
    private var quickConnectJob: Job? = null

    /** The sign-in to run again once the user trusts its server's certificate or accepts it being unencrypted. */
    private var resumeSignIn: (() -> Unit)? = null

    private val connections = SignInConnections(type, readServerLogin, prepareServerConnection, serverConnections) { signedInServer.address }

    /** The URL discovery last put in the form, and what was typed for it: a URL filled in here isn't one the user typed. */
    private var filledAddress: Pair<String, String>? = null

    private fun typedFor(address: String) = filledAddress?.takeIf { it.first == address }?.second ?: address

    private var pinJob: Job? = null

    /** The account's servers, once its PIN has been approved: what [ServerSignInStep.ChoosingServer] lists. */
    private var accountServers: List<AccountServer> = emptyList()

    /** Set before [step] turns to Authenticating, so that emission already names the server. */
    private var connectingTo: String? = null

    val uiState: StateFlow<ServerSignInUiState> =
        combine(
            form,
            step,
            events.flow,
            needsPro,
            combine(quickConnect, discoveredServers, gate.requested, ::Triple),
        ) { form, step, events, needsPro, (quickConnect, discoveredServers, localNetworkRequested) ->
            ServerSignInUiState(
                type,
                form,
                step,
                events,
                showProDisclosure = needsPro,
                // An offer lingers while the address is edited so the button doesn't flicker; a reason would describe another server
                quickConnect = quickConnect?.let { (address, answer) ->
                    answer.takeIf { it == QuickConnectAvailability.Available || address == form.address }
                },
                discoveredServers = discoveredServers,
                localNetworkRequested = localNetworkRequested,
                connectingTo = connectingTo.takeIf { step == ServerSignInStep.Authenticating },
            )
        }.stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(5_000),
            ServerSignInUiState(type, form.value, step.value, showProDisclosure = needsPro.value),
        )

    init {
        // Looked for once, as the sign-in opens (Jellyfin and Emby only): a server that answers later can still be typed in
        viewModelScope.launch {
            if (searchesNetwork && gate.await(localNetworkAccess.needsRequestToSearch())) discoverOnce()
        }
    }

    private fun discoverOnce() {
        if (!searchesNetwork || discoveryStarted) return
        discoveryStarted = true
        viewModelScope.launch { discoveredServers.value = serverDiscovery.discover(type) }
    }

    /** The screen's answer to [ServerSignInUiState.localNetworkRequested]: whether the user allowed local-network access. */
    fun onLocalNetworkResult(granted: Boolean) = gate.onResult(granted)

    private fun localNetworkDenied(retry: (() -> Unit)? = null) {
        retryAfterLocalNetworkDenied = retry
        step.value = ServerSignInStep.Failed(SignInError.LocalNetworkDenied)
    }

    /** Starts from what was entered in another type's sign-in, over this type's saved login, clearing any failure. */
    fun carryOver(from: ServerSignInForm) {
        form.update {
            it.copy(
                address = from.address,
                username = from.username,
                password = from.password,
                passwordRevealable = from.passwordRevealable,
                missing = emptySet(),
            )
        }
        onRetry()
    }

    fun onAddressChange(address: String) = form.update { it.copy(address = address, missing = it.missing - ServerSignInField.Address) }

    fun onUsernameChange(username: String) = form.update { it.copy(username = username, missing = it.missing - ServerSignInField.Username) }

    fun onPasswordChange(password: String) = form.update {
        it.copy(password = password, passwordRevealable = it.passwordRevealable || password.isEmpty(), missing = it.missing - ServerSignInField.Password)
    }

    fun onShowAdvancedChange(show: Boolean) = form.update { it.copy(showAdvanced = show) }

    fun onAddHeader() = form.update { it.copy(headers = it.headers + CustomHeader("", "")) }

    fun onHeaderChange(index: Int, name: String, value: String) = form.update {
        it.copy(headers = it.headers.mapIndexed { i, header -> if (i == index) CustomHeader(name, value) else header })
    }

    fun onRemoveHeader(index: Int) = form.update { it.copy(headers = it.headers.filterIndexed { i, _ -> i != index }) }

    /** Trusts the certificate [ServerSignInStep.UntrustedCertificate] showed, for its server alone, and signs in again. */
    fun onTrustCertificate() {
        val untrusted = step.value as? ServerSignInStep.UntrustedCertificate ?: return
        connections.trust(untrusted)
        step.value = ServerSignInStep.Form
        resumeSignIn?.invoke()
    }

    /** Goes on to the server [ServerSignInStep.UnencryptedAddress] warned about, and signs in. */
    fun onContinueUnencrypted() {
        val warned = step.value as? ServerSignInStep.UnencryptedAddress ?: return
        connections.acceptUnencrypted(warned.origin)
        step.value = ServerSignInStep.Form
        resumeSignIn?.invoke()
    }

    /** Shows the warning in place of signing in to [typed], when it needs one. */
    private fun warnIfUnencrypted(typed: String): Boolean {
        val origin = connections.unencryptedOrigin(type, typed) ?: return false
        step.value = ServerSignInStep.UnencryptedAddress(origin)
        return true
    }

    /** Turning it off forgets the saved login straight away. */
    fun onRememberPasswordChange(remember: Boolean) {
        form.update { it.copy(rememberPassword = remember) }
        if (!remember) authentications.getValue(type).forgetLogin()
    }

    fun onAuthenticate() {
        if (step.value != ServerSignInStep.Form) return
        if (type == MediaProviderType.Plex) return onSignInWithPin()
        val form = form.value
        val missing = missingFields(form)
        if (missing.isNotEmpty()) {
            this.form.update { it.copy(missing = missing) }
            return
        }
        resumeSignIn = ::onAuthenticate
        if (warnIfUnencrypted(form.address)) return
        step.value = ServerSignInStep.Authenticating
        viewModelScope.launch {
            if (!gate.await(localNetworkAccess.needsRequest(serverAddress(form.address)!!))) return@launch localNetworkDenied()
            val address = findAddress(form.address, SignInMethod.Password) ?: return@launch
            val login = ServerLogin(address, form.username, form.password)
            val origin = ServerOrigin.parse(address)
            when (val result = signInToServer(type, login, form.rememberPassword)) {
                SignInToServer.Result.Success -> {
                    onSignedIn(login.address, login.username)
                    connections.forgetUnused(inUse = listOfNotNull(origin))
                    finishSignIn()
                }

                is SignInToServer.Result.Failure -> step.value = connections.failedStep(origin, result.error)
            }
        }
    }

    /**
     * The URL of the server [typed] means, put in the form too so the user sees it; null once the step says why there
     * is none. Nothing secret is sent to find it.
     */
    private suspend fun findAddress(typed: String, method: SignInMethod): String? {
        val headers = form.value.headers
        val source = typedFor(typed)
        val result = contacting.withLock { findServerAddress(type, typed, method) { connections.prepare(it, headers, source) } }
        return when (result) {
            is FindServerAddress.Result.Found -> {
                filledAddress = result.address to source
                connections.prepare(listOf(result.address), headers, source)
                form.update { it.copy(address = result.address) }
                result.address
            }

            is FindServerAddress.Result.NotFound -> {
                val error = when (val verdict = result.verdict) {
                    is ProbeVerdict.Found -> SignInError.OtherServerType(verdict.type)
                    is ProbeVerdict.TlsFailed -> SignInError.InsecureConnection
                    ProbeVerdict.NotAMediaServer -> SignInError.NotAMediaServer(type)
                    ProbeVerdict.NoAnswer -> SignInError.NoAnswer
                }
                step.value = connections.failedStep(ServerOrigin.parse(result.address), error)
                null
            }
        }
    }

    /** Back to the form after a failed sign-in, which asks for the local-network permission again if that's what failed. */
    fun onRetry() {
        step.value = ServerSignInStep.Form
        gate.reset()
        val retry = retryAfterLocalNetworkDenied ?: return
        retryAfterLocalNetworkDenied = null
        retry()
    }

    fun onUseQuickConnect() {
        if (step.value != ServerSignInStep.Form) return
        if (quickConnectJob?.isActive == true) return
        val typed = form.value.address
        val url = serverAddress(typed) ?: run {
            form.update { it.copy(missing = it.missing + ServerSignInField.Address) }
            return
        }
        resumeSignIn = ::onUseQuickConnect
        if (warnIfUnencrypted(typed)) return
        step.value = ServerSignInStep.Authenticating
        quickConnectJob = viewModelScope.launch {
            if (!gate.await(localNetworkAccess.needsRequest(url))) return@launch localNetworkDenied()
            val address = findAddress(typed, SignInMethod.QuickConnect) ?: return@launch
            val origin = ServerOrigin.parse(address)
            signInWithQuickConnect(type, address).collect { state ->
                when (state) {
                    is SignInWithQuickConnect.State.AwaitingApproval -> step.value = ServerSignInStep.AwaitingCode(state.code)

                    SignInWithQuickConnect.State.Success -> {
                        // Quick Connect doesn't take a username, so only a different host tells it's another server
                        onSignedIn(address, username = null)
                        connections.forgetUnused(inUse = listOfNotNull(origin))
                        finishSignIn()
                    }

                    SignInWithQuickConnect.State.Expired -> step.value = ServerSignInStep.Failed(SignInError.QuickConnectExpired)

                    is SignInWithQuickConnect.State.Failed -> step.value = connections.failedStep(origin, state.error)
                }
            }
        }
    }

    /** Cancels an in-flight Quick Connect poll, whether the user backed out or the dialog is closing. */
    fun onCancelQuickConnect() {
        quickConnectJob?.cancel()
        quickConnectJob = null
        step.value = ServerSignInStep.Form
        connections.forgetUnused()
    }

    /**
     * Starts a plex.tv sign-in: shows the PIN and opens its web page, polls until the user approves it, then connects
     * to the account's server, or lists its servers to choose from when it has more than one.
     */
    fun onSignInWithPin() {
        if (step.value != ServerSignInStep.Form) return
        if (pinJob?.isActive == true) return
        pinJob = viewModelScope.launch {
            signInWithPin(type).collect { state ->
                when (state) {
                    is SignInWithPin.State.AwaitingApproval -> {
                        step.value = ServerSignInStep.AwaitingPin(state.pin.code, state.pin.authUrl, state.pin.linkUrl, state.pin.expiresInSeconds)
                        events.post(ServerSignInEvent.OpenUrl(state.pin.authUrl))
                    }

                    is SignInWithPin.State.Approved -> {
                        accountServers = state.servers
                        val only = state.servers.singleOrNull()
                        if (only != null) {
                            connectTo(only)
                        } else {
                            step.value = ServerSignInStep.ChoosingServer(state.servers.map { ServerChoice(it.id, it.name, it.owned) })
                        }
                    }

                    SignInWithPin.State.Expired -> step.value = ServerSignInStep.Failed(SignInError.PinExpired)

                    is SignInWithPin.State.Failed -> step.value = ServerSignInStep.Failed(state.error)
                }
            }
        }
    }

    /** Signs in to the account's server [id], from [ServerSignInStep.ChoosingServer]. */
    fun onChooseServer(id: String) {
        if (step.value !is ServerSignInStep.ChoosingServer) return
        val server = accountServers.firstOrNull { it.id == id } ?: return
        pinJob = viewModelScope.launch { connectTo(server) }
    }

    /** Stops waiting on the PIN, or choosing a server, and goes back to the start. */
    fun onCancelPin() {
        pinJob?.cancel()
        pinJob = null
        accountServers = emptyList()
        step.value = ServerSignInStep.Form
    }

    /**
     * The sign-in has left the screen (iOS: its view disappeared, while the view model stays cached for the rest of the
     * setup): a Quick Connect code or PIN nobody can see any more stops polling. A sign-in that has already connected
     * is left to finish.
     */
    fun onLeave() {
        when (step.value) {
            is ServerSignInStep.AwaitingCode -> onCancelQuickConnect()

            is ServerSignInStep.AwaitingPin, is ServerSignInStep.ChoosingServer, is ServerSignInStep.ServerUnreachable -> onCancelPin()

            ServerSignInStep.Form, is ServerSignInStep.Failed, is ServerSignInStep.UntrustedCertificate, is ServerSignInStep.UnencryptedAddress -> connections.forgetUnused()

            // Quick Connect still looking for the server
            ServerSignInStep.Authenticating -> if (quickConnectJob?.isActive == true) onCancelQuickConnect()

            else -> Unit
        }
    }

    override fun onCleared() {
        connections.forgetUnused()
    }

    fun onEventHandled(id: Long) = events.consume(id)

    /** Signs in to the account's [server]; switching from another server removes the downloads of the old one's songs. */
    private suspend fun connectTo(server: AccountServer) {
        connectingTo = server.name
        step.value = ServerSignInStep.Authenticating
        val retry: () -> Unit = { pinJob = viewModelScope.launch { connectTo(server) } }
        // Connecting probes every address. Without the permission a remote or relay one may still answer
        val needRequest = server.connections.filter(::needsLocalNetwork)
        val allowed = gate.await(needRequest.isNotEmpty())
        if (!allowed && needRequest.size == server.connections.size) return localNetworkDenied(retry)
        when (val result = connectToAccountServer(type, server)) {
            is ConnectToAccountServer.Result.Success -> {
                if (result.switchedServer) songDownloader.removeAll(type)
                finishSignIn()
            }

            is ConnectToAccountServer.Result.Failure -> step.value = ServerSignInStep.Failed(result.error)

            ConnectToAccountServer.Result.RejectedToken -> step.value = ServerSignInStep.Failed(SignInError.TokenRejected(server.name))

            is ConnectToAccountServer.Result.Unreachable -> {
                if (!allowed) return localNetworkDenied(retry)
                form.update { it.copy(address = "", missing = it.missing - ServerSignInField.Address) }
                step.value = ServerSignInStep.ServerUnreachable(
                    server = ServerChoice(server.id, server.name, server.owned),
                    tried = result.tried,
                    canChooseAnother = accountServers.size > 1,
                )
            }
        }
    }

    /**
     * Plex's LAN URIs are plex.direct hostnames, so the connection's own local flag and plain address count as well as
     * the URI.
     */
    private fun needsLocalNetwork(connection: ServerConnection): Boolean = (connection.local && localNetworkAccess.needsRequestToSearch()) ||
        localNetworkAccess.needsRequest(connection.uri) ||
        connection.address?.let(localNetworkAccess::needsRequest) == true

    /**
     * Connects to the server at the address typed into the form, from [ServerSignInStep.ServerUnreachable]: any server
     * on the account, with the token already held. A reason it can't be used shows on the step.
     */
    fun onConnectToAddress() {
        val current = step.value as? ServerSignInStep.ServerUnreachable ?: return
        if (current.checking) return
        val address = when (val parsed = plexServerAddress(form.value.address)) {
            is PlexAddressResult.Rejected -> return run { step.value = current.copy(addressError = parsed.error) }
            is PlexAddressResult.Valid -> parsed.address
        }
        step.value = current.copy(addressError = null, checking = true)
        pinJob = viewModelScope.launch { connectAtAddress(current, address) }
    }

    private suspend fun connectAtAddress(current: ServerSignInStep.ServerUnreachable, address: String) {
        if (!gate.await(localNetworkAccess.needsRequest(address))) {
            return localNetworkDenied { pinJob = viewModelScope.launch { connectAtAddress(current, address) } }
        }
        when (val result = connectToTypedAddress(type, accountServers, address)) {
            is ConnectToTypedAddress.Result.Success -> {
                if (result.switchedServer) songDownloader.removeAll(type)
                finishSignIn()
            }

            is ConnectToTypedAddress.Result.Failed -> step.value = current.copy(addressError = result.error, checking = false)
        }
    }

    /** Tries the chosen server's connections again with the token already held: no new PIN. */
    fun onRetryConnect() {
        val current = step.value as? ServerSignInStep.ServerUnreachable ?: return
        if (current.checking) return
        val server = accountServers.firstOrNull { it.id == current.server.id } ?: return
        pinJob = viewModelScope.launch { connectTo(server) }
    }

    /** Back to the account's server list when it has more than one server; otherwise stops the sign-in. */
    fun onBackToServers() {
        val current = step.value as? ServerSignInStep.ServerUnreachable ?: return
        pinJob?.cancel()
        if (current.canChooseAnother) {
            step.value = ServerSignInStep.ChoosingServer(accountServers.map { ServerChoice(it.id, it.name, it.owned) })
        } else {
            onCancelPin()
        }
    }

    /** Shows the success message for a moment, then lets the dialog close. */
    private suspend fun finishSignIn() {
        step.value = ServerSignInStep.Connected
        events.post(ServerSignInEvent.Connected)
        delay(SUCCESS_SHOWN_MILLIS)
        events.post(ServerSignInEvent.Finished)
    }

    /** Removes the downloads when [address] and [username] (if known) name another server than [signedInServer]. */
    private suspend fun onSignedIn(address: String, username: String?) {
        val previous = signedInServer
        val otherAddress = previous.address?.let { !isSameServerHost(it, address) } ?: true
        val otherUser = username != null && previous.username != null && !previous.username.equals(username, ignoreCase = true)
        if (otherAddress || otherUser) songDownloader.removeAll(type)
        signedInServer = SavedServerLogin(address, username ?: previous.username.takeUnless { otherAddress })
    }

    private fun missingFields(form: ServerSignInForm): Set<ServerSignInField> = buildSet {
        if (serverAddress(form.address) == null) add(ServerSignInField.Address)
        // A Subsonic sign-in with no username is an API key's, in the password field
        if (form.username.isEmpty() && type != MediaProviderType.Subsonic) add(ServerSignInField.Username)
        if (type == MediaProviderType.Subsonic && form.password.isEmpty()) add(ServerSignInField.Password)
    }

    private companion object {
        const val SUCCESS_SHOWN_MILLIS = 1_000L
        const val QUICK_CONNECT_CHECK_DEBOUNCE_MILLIS = 500L
    }
}
