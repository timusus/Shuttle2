package com.simplecityapps.provider.plex.http

import com.simplecityapps.mediaprovider.ClientIdentity
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.header

/**
 * Sends the `X-Plex-*` client identity on every request, so sign-in and library calls share one identity instead of each call site building its own.
 * The headers are built per request, because reading the client id at construction would open the secure store on main.
 */
fun HttpClientConfig<*>.sendPlexClientHeaders(clientIdentity: ClientIdentity) {
    defaultRequest {
        plexClientHeaders(clientIdentity).forEach { (name, value) -> header(name, value) }
    }
}
