package com.simplecityapps.shuttle.ui.screens.sources.servers

import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.server.CustomHeader
import com.simplecityapps.shuttle.server.ServerConnectionStore
import com.simplecityapps.shuttle.server.ServerOrigin

internal class SignInConnections(
    private val type: MediaProviderType,
    private val readServerLogin: ReadServerLogin,
    private val prepareServerConnection: PrepareServerConnection,
    private val serverConnections: ServerConnectionStore,
    initial: ServerOrigin?,
) {
    /**
     * The servers whose custom headers or trusted certificate this sign-in may have saved: the one it opened with and
     * each address it tried. Only the server's saved address keeps them (see [forgetUnused]).
     */
    private val touchedOrigins = listOfNotNull(initial).toMutableSet()

    /**
     * Saves the [headers] for the servers at [addresses] before they're contacted, so the sign-in sends them, and
     * forgets any certificate they refused before: a refusal recorded from here on is this attempt's.
     */
    fun prepare(addresses: List<String>, headers: List<CustomHeader>) {
        val origins = addresses.mapNotNull(ServerOrigin::parse).distinct()
        forgetUnused(inUse = origins)
        touchedOrigins += origins
        origins.forEach { prepareServerConnection(it, headers) }
    }

    /**
     * Forgets the headers and trusted certificate this sign-in saved for any server but the one whose address is saved
     * (which removing the server forgets, [ForgetServer]) and [inUse]: an address the user tried and moved on from, or
     * the server another one replaced, keeps no proxy token or trusted certificate behind.
     */
    fun forgetUnused(inUse: List<ServerOrigin> = emptyList()) {
        val saved = readServerLogin(type).address?.let(ServerOrigin::parse)
        val unused = touchedOrigins.filter { it != saved && it !in inUse }
        unused.forEach { serverConnections.forget(it) }
        touchedOrigins -= unused.toSet()
    }

    /** The step a failed sign-in to [origin] shows: the certificate to trust when it refused one, else [error]. */
    fun failedStep(origin: ServerOrigin?, error: SignInError): ServerSignInStep {
        val fingerprint = origin?.let { serverConnections.rejectedCertificate(it) }
        return if (fingerprint != null) ServerSignInStep.UntrustedCertificate(origin, fingerprint, error) else ServerSignInStep.Failed(error)
    }

    fun trust(untrusted: ServerSignInStep.UntrustedCertificate) {
        serverConnections.trustCertificate(untrusted.origin, untrusted.fingerprint)
    }
}
