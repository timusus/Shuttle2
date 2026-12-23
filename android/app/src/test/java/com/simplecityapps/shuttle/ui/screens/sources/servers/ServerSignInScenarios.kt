package com.simplecityapps.shuttle.ui.screens.sources.servers

import com.simplecityapps.mediaprovider.server.DiscoveredServer
import com.simplecityapps.mediaprovider.server.PlexAddressError
import com.simplecityapps.mediaprovider.server.TriedConnection
import com.simplecityapps.mediaprovider.server.TriedKind
import com.simplecityapps.shuttle.model.MediaProviderType

fun serverSignInForm(
    type: MediaProviderType = MediaProviderType.Jellyfin,
    form: ServerSignInForm = ServerSignInForm(address = "http://"),
    showProDisclosure: Boolean = false,
    quickConnectEnabled: Boolean = false,
    discoveredServers: List<DiscoveredServer> = emptyList(),
) = ServerSignInUiState(type, form, showProDisclosure = showProDisclosure, quickConnectEnabled = quickConnectEnabled, discoveredServers = discoveredServers)

fun serverSignInAuthenticating(type: MediaProviderType = MediaProviderType.Jellyfin) = ServerSignInUiState(type, form = ServerSignInForm(address = "http://jellyfin.local:8096/"), step = ServerSignInStep.Authenticating)

fun serverSignInAwaitingCode(code: String, type: MediaProviderType = MediaProviderType.Jellyfin) = ServerSignInUiState(type, step = ServerSignInStep.AwaitingCode(code))

fun serverSignInAwaitingPin(
    code: String = "H7KQ",
    authUrl: String = "https://app.plex.tv/auth#?code=H7KQ",
) = ServerSignInUiState(MediaProviderType.Plex, step = ServerSignInStep.AwaitingPin(code, authUrl, "https://plex.tv/link", 1800))

fun serverSignInChoosingServer(vararg servers: ServerChoice) = ServerSignInUiState(MediaProviderType.Plex, step = ServerSignInStep.ChoosingServer(servers.toList()))

fun serverSignInServerUnreachable(
    address: String = "",
    addressError: PlexAddressError? = null,
    checking: Boolean = false,
    canChooseAnother: Boolean = false,
) = ServerSignInUiState(
    MediaProviderType.Plex,
    form = ServerSignInForm(address = address),
    step = ServerSignInStep.ServerUnreachable(
        server = ServerChoice("home", "Home", owned = true),
        tried = listOf(
            TriedConnection(TriedKind.Local, "192.168.1.20"),
            TriedConnection(TriedKind.Remote, "198.51.100.4"),
            TriedConnection(TriedKind.Relay, null),
        ),
        addressError = addressError,
        checking = checking,
        canChooseAnother = canChooseAnother,
    ),
)

fun serverSignInConnected(type: MediaProviderType = MediaProviderType.Jellyfin) = ServerSignInUiState(type, step = ServerSignInStep.Connected)

fun serverSignInFailed(
    message: String,
    type: MediaProviderType = MediaProviderType.Jellyfin,
) = ServerSignInUiState(type, step = ServerSignInStep.Failed(SignInError.Other(message)))

/** A Jellyfin sign-in whose address turned out to be a [found] server. */
fun serverSignInOtherType(found: MediaProviderType) = ServerSignInUiState(
    MediaProviderType.Jellyfin,
    form = ServerSignInForm(address = "http://192.168.1.20:8096", username = "sam"),
    step = ServerSignInStep.Failed(SignInError.OtherServerType(found)),
)
