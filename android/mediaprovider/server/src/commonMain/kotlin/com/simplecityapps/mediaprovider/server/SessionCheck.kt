package com.simplecityapps.mediaprovider.server

import com.simplecityapps.networking.retrofit.NetworkResult
import com.simplecityapps.networking.retrofit.error.RemoteServiceHttpError
import io.ktor.http.HttpStatusCode
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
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

    /** The token last asked about, and when it may be asked about again. */
    private var lastAsked: Pair<String, TimeMark>? = null

    /**
     * Signs out if the server rejects the stored session, and only then. A token the server answered for isn't asked
     * about again for a few minutes, and one it didn't only after a short wait, so a run of refusals sends one request.
     */
    suspend fun check() = lock.withLock {
        val credentials = credentialStore.authenticatedCredentials ?: return@withLock
        val address = credentialStore.address ?: return@withLock
        val askedRecently = lastAsked?.let { (token, again) -> token == credentials.accessToken && !again.hasPassedNow() } == true
        if (askedRecently) return@withLock
        val result = credentialStore.checkSession(credentials, request(address, credentials))
        lastAsked = credentials.accessToken to timeSource.markNow() + if (result.settlesSession()) 5.minutes else 15.seconds
    }

    /** Whether the server judged the token, rather than timing out or failing on its own account. */
    private fun NetworkResult<Any>.settlesSession(): Boolean = when (this) {
        is NetworkResult.Success -> true

        is NetworkResult.Failure -> (error as? RemoteServiceHttpError)?.httpStatusCode in
            listOf(HttpStatusCode.Unauthorized, HttpStatusCode.Forbidden)
    }
}
