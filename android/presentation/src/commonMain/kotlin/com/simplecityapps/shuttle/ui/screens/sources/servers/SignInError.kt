package com.simplecityapps.shuttle.ui.screens.sources.servers

import com.simplecityapps.shuttle.model.MediaProviderType

/** Why a server sign-in failed, for each platform to put into words. */
sealed interface SignInError {
    /** The server refused the username or password. */
    data object WrongCredentials : SignInError

    data object QuickConnectExpired : SignInError

    data object QuickConnectDenied : SignInError

    /** The user refused the permission to reach devices on the local network. */
    data object LocalNetworkDenied : SignInError

    /** A request to plex.tv got no answer. */
    data object PlexTvUnreachable : SignInError

    data object PinExpired : SignInError

    /** The server at the address is a [serverType] one, which the sign-in can switch to. */
    data class OtherServerType(val serverType: MediaProviderType) : SignInError

    /** Something answered at the address, but not an [expected] server. */
    data class NotAMediaServer(val expected: MediaProviderType) : SignInError

    /** Nothing answered at the address. */
    data object NoAnswer : SignInError

    /** The connection couldn't be secured, with no certificate to offer to trust. */
    data object InsecureConnection : SignInError

    /** The Plex account has no server. */
    data object NoServers : SignInError

    /** The Plex account can see a server, but none has been shared with it. */
    data object NotShared : SignInError

    /** The server answered but won't take the account's token. */
    data class TokenRejected(val serverName: String) : SignInError

    /** A failure that carries nothing to say about itself. */
    data object Unknown : SignInError

    /** Anything unclassified, as [detail]: the failure's own text. */
    data class Other(val detail: String) : SignInError
}
