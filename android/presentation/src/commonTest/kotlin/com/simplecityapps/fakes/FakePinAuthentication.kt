package com.simplecityapps.fakes

import com.simplecityapps.mediaprovider.server.AccountServer
import com.simplecityapps.mediaprovider.server.PinAuthentication
import com.simplecityapps.mediaprovider.server.PlexAddressError
import com.simplecityapps.mediaprovider.server.ServerAddressFailure
import com.simplecityapps.mediaprovider.server.ServerConnection
import com.simplecityapps.mediaprovider.server.SignInPin
import com.simplecityapps.shuttle.analytics.ConnectionKind
import kotlinx.coroutines.CompletableDeferred

/**
 * A PIN sign-in whose PIN is approved once [approveAfterChecks] checks have seen it waiting (never, if null), and whose
 * account has [servers]. [signedInTo] names the server signed in now, by id.
 */
class FakePinAuthentication : PinAuthentication {
    var pin = SignInPin(id = 1, code = "ABCD", authUrl = "https://app.plex.tv/auth#?code=ABCD", linkUrl = "https://plex.tv/link", expiresInSeconds = 900)
    var createFailure: Throwable? = null
    var checkFailure: Throwable? = null

    /** Failures the next checks return, one each, before [checkFailure] or the approval logic apply. */
    val failuresBeforeChecks = ArrayDeque<Throwable>()
    var serversFailure: Throwable? = null
    var connectFailure: Throwable? = null
    var connectedKind: ConnectionKind? = ConnectionKind.RemoteHttps
    var approveAfterChecks: Int? = 0
    var servers = listOf(server("home", "Home"))
    var signedInTo: String? = null
    var checkCount = 0
    val serversRequestedWith = mutableListOf<String>()
    val connected = mutableListOf<AccountServer>()

    override suspend fun createPin(): Result<SignInPin> = createFailure?.let { Result.failure(it) } ?: Result.success(pin)

    override suspend fun checkPin(pin: SignInPin): Result<String?> {
        failuresBeforeChecks.removeFirstOrNull()?.let { return Result.failure(it) }
        checkFailure?.let { return Result.failure(it) }
        val approved = approveAfterChecks?.let { checkCount >= it } ?: false
        checkCount++
        return Result.success(if (approved) ACCOUNT_TOKEN else null)
    }

    override suspend fun servers(accountToken: String): Result<List<AccountServer>> {
        serversRequestedWith += accountToken
        return serversFailure?.let { Result.failure(it) } ?: Result.success(servers)
    }

    override fun isSignedInTo(server: AccountServer): Boolean = server.id == signedInTo

    /** Holds [connect] open until completed, for a test to look at the sign-in while it connects. */
    var connectPending: CompletableDeferred<Unit>? = null

    override suspend fun connect(server: AccountServer): Result<ConnectionKind?> {
        connectPending?.await()
        connectFailure?.let { return Result.failure(it) }
        connected += server
        signedInTo = server.id
        return Result.success(connectedKind)
    }

    /** Why the next [connectAt] fails, or null to connect to [servers] entry [addressServerId]. */
    var connectAtFailure: PlexAddressError? = null
    var addressServerId: String? = null
    val connectedAt = mutableListOf<String>()

    override suspend fun connectAt(servers: List<AccountServer>, address: String): Result<AccountServer> {
        connectedAt += address
        connectAtFailure?.let { return Result.failure(ServerAddressFailure(it)) }
        val server = servers.first { addressServerId == null || it.id == addressServerId }
        signedInTo = server.id
        return Result.success(server)
    }

    companion object {
        const val ACCOUNT_TOKEN = "account-token"

        fun server(id: String, name: String, owned: Boolean = true) = AccountServer(
            id = id,
            name = name,
            owned = owned,
            accessToken = "$id-token",
            connections = listOf(ServerConnection("https://$id.example:32400")),
        )
    }
}
