package com.simplecityapps.shuttle.ui.screens.sources.servers

import com.simplecityapps.mediaprovider.server.AccountServer
import com.simplecityapps.mediaprovider.server.PinAuthentication
import com.simplecityapps.mediaprovider.server.PlexAddressError
import com.simplecityapps.mediaprovider.server.ServerAddressFailure
import com.simplecityapps.shuttle.analytics.MonetisationAnalytics
import com.simplecityapps.shuttle.analytics.SignInMethod
import com.simplecityapps.shuttle.analytics.connectionKind
import com.simplecityapps.shuttle.model.MediaProviderType
import dev.zacsweers.metro.Inject

/**
 * Connects to the one of the account's servers that answers at a typed address, a full URL from [plexServerAddress].
 * `http://` to a non-local address is refused here too, before any request goes out.
 */
class ConnectToTypedAddress @Inject constructor(
    private val authentications: Map<MediaProviderType, PinAuthentication>,
    private val analytics: MonetisationAnalytics,
) {
    sealed interface Result {
        data class Success(val switchedServer: Boolean) : Result

        data class Failed(val error: PlexAddressError) : Result
    }

    suspend operator fun invoke(type: MediaProviderType, servers: List<AccountServer>, address: String): Result {
        if (hasUnsupportedParts(address)) return Result.Failed(PlexAddressError.Invalid)
        if (address.startsWith("http://", ignoreCase = true) && !isLocalAddress(address)) return Result.Failed(PlexAddressError.Unencrypted)
        val authentication = authentications.getValue(type)
        val signedInTo = servers.firstOrNull(authentication::isSignedInTo)
        return authentication.connectAt(servers, address).fold(
            onSuccess = { server ->
                analytics.serverConnected(type, SignInMethod.Pin, connectionKind(address))
                Result.Success(switchedServer = signedInTo?.id != server.id)
            },
            // No sign_in_failed: every Connect tap would log one; the automatic probe already reports the failure once.
            onFailure = { error ->
                Result.Failed((error as? ServerAddressFailure)?.error ?: PlexAddressError.NoAnswer)
            },
        )
    }
}
