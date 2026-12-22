package com.simplecityapps.provider.plex.http

import com.simplecityapps.mediaprovider.server.PlexAddressError
import com.simplecityapps.networking.networkResult
import com.simplecityapps.networking.retrofit.NetworkResult
import com.simplecityapps.shuttle.logging.Logger
import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** [uri] without its query, which is where a token would be; for logs. */
internal fun redactToken(uri: String): String = uri.substringBefore('?')

/** plex.tv's account API: sign-in PINs and the account's servers, plus whether a server answers at an address. */
class UserService(private val client: HttpClient) {
    /** A short PIN, which works at plex.tv/link as well as in Plex's web sign-in. */
    suspend fun createPin(): NetworkResult<Pin> = client.networkResult {
        post(PINS_URL) {
            parameter("strong", "false")
        }
    }

    suspend fun pin(
        id: Long,
        code: String
    ): NetworkResult<Pin> = client.networkResult {
        get("$PINS_URL/$id") {
            parameter("code", code)
        }
    }

    /** Everything the account signed in with [accountToken] can reach: servers, players and the like, owned or shared. */
    suspend fun resources(accountToken: String): NetworkResult<List<Resource>> = client.networkResult {
        get(RESOURCES_URL) {
            parameter("includeHttps", "1")
            parameter("includeRelay", "1")
            header(PLEX_TOKEN, accountToken)
        }
    }

    /** Whether a Plex server answers its `/identity` at [uri] within [timeoutMillis]. Never throws. */
    suspend fun isReachable(
        uri: String,
        timeoutMillis: Long = PROBE_TIMEOUT_MILLIS
    ): Boolean = withTimeoutOrNull(timeoutMillis) {
        try {
            val status = client.get("${uri.trimEnd('/')}/identity").status
            logger.debug { "probe ${redactToken(uri)}: HTTP ${status.value}" }
            status.isSuccess()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.debug { "probe ${redactToken(uri)}: ${e::class.simpleName}" }
            false
        }
    } ?: run {
        logger.debug { "probe ${redactToken(uri)}: timed out after ${timeoutMillis}ms" }
        false
    }

    /** The `machineIdentifier` the server at [uri] reports on its `/identity`, which is its account resource's `clientIdentifier`; null when nothing answers there. Never throws. */
    suspend fun identity(
        uri: String,
        timeoutMillis: Long = PROBE_TIMEOUT_MILLIS
    ): String? = withTimeoutOrNull(timeoutMillis) {
        try {
            val response = client.get("${uri.trimEnd('/')}/identity")
            logger.debug { "identity ${redactToken(uri)}: HTTP ${response.status.value}" }
            if (response.status.isSuccess()) response.body<IdentityResult>().mediaContainer.machineIdentifier else null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.debug { "identity ${redactToken(uri)}: ${e::class.simpleName}" }
            null
        }
    }

    /**
     * Why the server at [uri] won't take [token], or null when it does (only a 2xx answer counts): [PlexAddressError.NotAccepted]
     * for a 401 or 403, [PlexAddressError.NoAnswer] for a timeout, a failed request or any other status.
     */
    suspend fun acceptsToken(
        uri: String,
        token: String,
        timeoutMillis: Long = PROBE_TIMEOUT_MILLIS
    ): PlexAddressError? {
        val status = withTimeoutOrNull(timeoutMillis) {
            try {
                client.get("${uri.trimEnd('/')}/") { header(PLEX_TOKEN, token) }.status
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.debug { "token check ${redactToken(uri)}: ${e::class.simpleName}" }
                null
            }
        } ?: return PlexAddressError.NoAnswer
        logger.debug { "token check ${redactToken(uri)}: HTTP ${status.value}" }
        return when {
            status.isSuccess() -> null
            status == HttpStatusCode.Unauthorized || status == HttpStatusCode.Forbidden -> PlexAddressError.NotAccepted
            else -> PlexAddressError.NoAnswer
        }
    }

    companion object {
        private val logger = Logger.tagged("PlexUserService")
        const val PINS_URL = "https://plex.tv/api/v2/pins"
        const val RESOURCES_URL = "https://plex.tv/api/v2/resources"
        const val PROBE_TIMEOUT_MILLIS = 6_000L
    }
}
