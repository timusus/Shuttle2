package com.simplecityapps.mediaprovider.server

import com.simplecityapps.shuttle.model.MediaProviderType

/**
 * Asks what is at an address, without signing in. Each provider binds its own, keyed by its `MediaProviderType`.
 * The server's custom headers and trusted certificate apply, as they do to any request.
 */
fun interface ServerProbe {
    suspend fun probe(address: String): ProbeVerdict
}

sealed interface ProbeVerdict {
    /** A media server answered. Its [type] may not be the one the probe was for, which the caller compares. */
    data class Found(val type: MediaProviderType, val name: String?, val version: String?) : ProbeVerdict

    data object NoAnswer : ProbeVerdict

    /** The connection couldn't be secured. [fingerprint] is the refused certificate's, to offer to trust, when that was why. */
    data class TlsFailed(val fingerprint: String?) : ProbeVerdict

    /** Something answered that isn't a server this app knows. */
    data object NotAMediaServer : ProbeVerdict
}
