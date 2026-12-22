package com.simplecityapps.shuttle.ui.screens.sources.servers

import com.simplecityapps.mediaprovider.server.AccountServer
import com.simplecityapps.mediaprovider.server.PinAuthentication
import com.simplecityapps.mediaprovider.server.PlexAddressError
import com.simplecityapps.mediaprovider.server.ServerAddressFailure
import com.simplecityapps.mediaprovider.server.ServerUnreachable
import com.simplecityapps.mediaprovider.server.TriedConnection
import com.simplecityapps.shuttle.analytics.MonetisationAnalytics
import com.simplecityapps.shuttle.analytics.SignInFailureClassifier
import com.simplecityapps.shuttle.analytics.SignInMethod
import com.simplecityapps.shuttle.analytics.SignInStage
import com.simplecityapps.shuttle.analytics.connectionKind
import com.simplecityapps.shuttle.model.MediaProviderType
import dev.zacsweers.metro.Inject

/**
 * Signs in to [server], one of the servers [SignInWithPin] listed, and records the sign-in (or why it failed) for
 * analytics; the failure is always the probe for a connection that answers, so its stage is discovery. Its success says whether it switched servers: false when [server] was already the one signed in.
 */
class ConnectToAccountServer @Inject constructor(
    private val authentications: Map<MediaProviderType, PinAuthentication>,
    private val analytics: MonetisationAnalytics,
    private val classifyFailure: SignInFailureClassifier,
) {
    sealed interface Result {
        data class Success(val switchedServer: Boolean) : Result

        /** [message] says what went wrong, for the user. */
        data class Failure(val message: String) : Result

        /** No connection to the server answered; [tried] is what was probed. */
        data class Unreachable(val tried: List<TriedConnection>) : Result

        /** The typed address didn't connect, for [error]. */
        data class AddressFailed(val error: PlexAddressError) : Result
    }

    suspend operator fun invoke(type: MediaProviderType, server: AccountServer): Result {
        val authentication = authentications.getValue(type)
        val sameServer = authentication.isSignedInTo(server)
        return authentication.connect(server).fold(
            onSuccess = { connection ->
                analytics.serverConnected(type, SignInMethod.Pin, connection)
                Result.Success(switchedServer = !sameServer)
            },
            onFailure = { error ->
                analytics.signInFailed(type, SignInMethod.Pin, classifyFailure.classify(error), SignInStage.Discovery)
                if (error is ServerUnreachable) Result.Unreachable(error.tried) else Result.Failure(error.message.orEmpty())
            },
        )
    }

    /**
     * Connects to the one of [servers] that answers at [address], a full URL from [plexServerAddress]. `http://` to a
     * non-local address is refused here too, before any request goes out.
     */
    suspend fun toAddress(type: MediaProviderType, servers: List<AccountServer>, address: String): Result {
        if (hasUnsupportedParts(address)) return Result.AddressFailed(PlexAddressError.Invalid)
        if (address.startsWith("http://", ignoreCase = true) && !isLocalAddress(address)) return Result.AddressFailed(PlexAddressError.Unencrypted)
        val authentication = authentications.getValue(type)
        val signedInTo = servers.firstOrNull(authentication::isSignedInTo)
        return authentication.connectAt(servers, address).fold(
            onSuccess = { server ->
                analytics.serverConnected(type, SignInMethod.Pin, connectionKind(address))
                Result.Success(switchedServer = signedInTo?.id != server.id)
            },
            // No sign_in_failed: every Connect tap would log one; the automatic probe already reports the failure once.
            onFailure = { error ->
                Result.AddressFailed((error as? ServerAddressFailure)?.error ?: PlexAddressError.NoAnswer)
            },
        )
    }
}
