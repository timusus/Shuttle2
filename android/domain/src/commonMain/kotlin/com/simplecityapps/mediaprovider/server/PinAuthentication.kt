package com.simplecityapps.mediaprovider.server

import com.simplecityapps.shuttle.analytics.ConnectionKind

/**
 * A sign-in PIN waiting for the user to approve it: in the browser at [authUrl] on this device, or by entering [code]
 * at [linkUrl] on any other. It runs out after [expiresInSeconds].
 */
data class SignInPin(
    val id: Long,
    val code: String,
    val authUrl: String,
    val linkUrl: String,
    val expiresInSeconds: Int,
)

/**
 * One way to reach an [AccountServer]: its [uri], whether that's on the local network or through the provider's relay,
 * and the plain [address] (an IP) and [port] behind it, when the provider says.
 */
data class ServerConnection(
    val uri: String,
    val local: Boolean = false,
    val relay: Boolean = false,
    val address: String? = null,
    val port: Int? = null,
)

/**
 * A server on the signed-in account: the user's own ([owned]) or one shared with them. [accessToken] is the token this
 * server takes from the user, which isn't the account's.
 */
data class AccountServer(
    val id: String,
    val name: String,
    val owned: Boolean,
    val accessToken: String,
    val connections: List<ServerConnection>,
)

/**
 * Signs in to a provider's account with a PIN the user approves on the provider's website, then to one of the
 * account's servers, over its provider's authentication manager. Plex only. A [Result] failure's message is already
 * fit to show the user.
 */
interface PinAuthentication {
    suspend fun createPin(): Result<SignInPin>

    /** The account's token once the user has approved [pin]; null while it's still waiting. */
    suspend fun checkPin(pin: SignInPin): Result<String?>

    /** The servers the account signed in with [accountToken] can play from. */
    suspend fun servers(accountToken: String): Result<List<AccountServer>>

    /** Whether [server] is the one signed in now, at the saved address or under the saved session. */
    fun isSignedInTo(server: AccountServer): Boolean

    /** Finds a connection to [server] that answers, then saves it and the server's token as the session; succeeds with its kind. */
    suspend fun connect(server: AccountServer): Result<ConnectionKind?>

    /**
     * Connects to the server at [address], a full URL the user typed: whichever of [servers] answers there, saved as in
     * [connect]. Fails with a [ServerAddressFailure] saying why. Never sends a request over `http://` to a non-local
     * address; the caller checks that.
     */
    suspend fun connectAt(servers: List<AccountServer>, address: String): Result<AccountServer>
}

/** How a connection [TriedConnection] probed reaches its server. */
enum class TriedKind { Local, Remote, Relay }

/** One connection a sign-in probed to a server, with its plain [host] (an IP) when the provider says; null for a relay. */
data class TriedConnection(val kind: TriedKind, val host: String?)

/** Why a typed server address didn't connect. [Invalid] and [Unencrypted] are caught before any request goes out. */
enum class PlexAddressError { Invalid, Unencrypted, NoAnswer, NotOnAccount, NotAccepted }

/** [PinAuthentication.connect] found no connection to [serverName] that answers; [tried] is what it probed. */
class ServerUnreachable(val serverName: String, val tried: List<TriedConnection>) : Exception("Couldn't reach the server. Check it's running, then try again.")

/** [PinAuthentication.connect] reached [serverName], which won't take the user's token for it. */
class ServerRejectedToken(val serverName: String) : Exception("The server rejected the token")

/** [PinAuthentication.servers] found servers on the account, none of which it has a token for. */
class ServersNotShared : Exception("No server on the account is shared with the user")

/** [PinAuthentication.connectAt] failed for [error]. */
class ServerAddressFailure(val error: PlexAddressError) : Exception(error.name)
