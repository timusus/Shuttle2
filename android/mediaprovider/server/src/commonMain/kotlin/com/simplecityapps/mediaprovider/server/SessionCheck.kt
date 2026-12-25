package com.simplecityapps.mediaprovider.server

import com.simplecityapps.networking.retrofit.NetworkResult
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Asks a server, with one cheap authenticated [request], whether the stored session is still good. */
class SessionCheck(
    private val credentialStore: ServerCredentialStore,
    private val timeSource: TimeSource = TimeSource.Monotonic,
    private val request: suspend (address: String, credentials: AuthenticatedCredentials) -> NetworkResult<Any>
) {
    private val lock = Mutex()
    private var lastAsked: Pair<String, TimeMark>? = null

    /**
     * Signs out if the server rejects the stored session, and only then. A token already asked about in the last few
     * minutes isn't asked about again, so a run of refusals sends one request.
     */
    suspend fun check() = lock.withLock {
        val credentials = credentialStore.authenticatedCredentials ?: return@withLock
        val address = credentialStore.address ?: return@withLock
        val askedRecently = lastAsked?.let { (token, at) -> token == credentials.accessToken && at.elapsedNow() < 5.minutes } == true
        if (askedRecently) return@withLock
        credentialStore.checkSession(credentials, request(address, credentials))
        lastAsked = credentials.accessToken to timeSource.markNow()
    }
}
