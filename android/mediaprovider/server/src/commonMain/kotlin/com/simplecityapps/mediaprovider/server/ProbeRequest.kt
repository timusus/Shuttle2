package com.simplecityapps.mediaprovider.server

import com.simplecityapps.networking.retrofit.NetworkResult
import com.simplecityapps.shuttle.analytics.SignInFailureReason
import com.simplecityapps.shuttle.server.ServerConnectionStore
import com.simplecityapps.shuttle.server.ServerOrigin
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.withTimeoutOrNull

// Short, since several candidate addresses are probed before the user sees anything
private val PROBE_TIMEOUT = 3.seconds

/** A [ServerProbe]'s answer for [address]: [verdict] of what [request] returned, or why it returned nothing. */
suspend fun <T : Any> probeServer(
    address: String,
    serverConnections: ServerConnectionStore,
    request: suspend () -> NetworkResult<T>,
    verdict: (T) -> ProbeVerdict
): ProbeVerdict = when (val result = withTimeoutOrNull(PROBE_TIMEOUT) { request() }) {
    null -> ProbeVerdict.NoAnswer

    is NetworkResult.Success -> verdict(result.body)

    is NetworkResult.Failure -> when (NetworkSignInFailureClassifier().classify(result.error)) {
        SignInFailureReason.Tls -> ProbeVerdict.TlsFailed(ServerOrigin.parse(address)?.let(serverConnections::rejectedCertificate))

        SignInFailureReason.Offline, SignInFailureReason.Timeout, SignInFailureReason.Unreachable -> ProbeVerdict.NoAnswer

        // An error status or a body that doesn't decode: something is there
        else -> ProbeVerdict.NotAMediaServer
    }
}
