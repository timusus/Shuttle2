package com.simplecityapps.provider.plex

import com.simplecityapps.mediaprovider.server.ServerConnection
import com.simplecityapps.shuttle.analytics.ConnectionKind
import com.simplecityapps.shuttle.analytics.connectionKind
import io.ktor.http.Url
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope

/**
 * [connections] in the order a sign-in tries them: on the local network before across the internet, the relay
 * (bandwidth-capped) last, and HTTPS before plain HTTP within each.
 */
internal fun orderConnections(connections: List<ServerConnection>): List<ServerConnection> = connections.sortedWith(
    compareBy<ServerConnection> { it.relay }
        .thenBy { !it.local }
        .thenBy { !it.uri.startsWith("https://", ignoreCase = true) }
)

/**
 * The uris to probe for [connections], in [orderConnections]' order, each local connection's plain
 * `http://address:port` straight after its own uri. A LAN-only server behind a router that won't resolve its
 * `plex.direct` name still answers on its IP. Remote and relay connections get no twin: the token would cross the
 * internet unencrypted.
 */
internal fun probeUris(connections: List<ServerConnection>): List<String> = orderConnections(connections)
    .flatMap { connection ->
        val plain = connection.address?.takeIf { connection.local && !connection.relay }?.let { address ->
            val host = if (':' in address) "[$address]" else address
            "http://$host:${connection.port ?: PLEX_DEFAULT_PORT}"
        }
        listOfNotNull(connection.uri, plain)
    }
    .distinct()

private const val PLEX_DEFAULT_PORT = 32400

/**
 * The first of [connections]' [probeUris] that [probe] says answers, or null when none does. The probes run at once,
 * so a dead address costs one timeout rather than one each; the rest are cancelled as soon as the answer is known.
 */
internal suspend fun firstReachable(
    connections: List<ServerConnection>,
    probe: suspend (uri: String) -> Boolean
): String? = coroutineScope {
    val probes = probeUris(connections).map { uri -> uri to async { probe(uri) } }
    try {
        probes.firstOrNull { (_, reachable) -> reachable.await() }?.first
    } finally {
        probes.forEach { (_, reachable) -> reachable.cancel() }
    }
}

/**
 * The kind of connection [uri], one of [connections]' probe uris, is: Plex's own word on relay and local, then its scheme.
 * A uri that matches none (can't happen for a probed one) is classified by its address alone.
 */
internal fun connectionKindOf(connections: List<ServerConnection>, uri: String): ConnectionKind? {
    val connection = connections.firstOrNull { it.uri == uri } ?: connections.firstOrNull { it.matches(uri) }
        ?: return connectionKind(uri)
    val https = uri.startsWith("https://", ignoreCase = true)
    return when {
        connection.relay -> ConnectionKind.Relay
        connection.local -> if (https) ConnectionKind.LocalHttps else ConnectionKind.LocalHttp
        else -> if (https) ConnectionKind.RemoteHttps else ConnectionKind.RemoteHttp
    }
}

/** Whether [address] (as the user typed it, or a saved uri) names this connection: its uri's host or its plain IP, on its port. */
internal fun ServerConnection.matches(address: String): Boolean {
    val saved = runCatching { Url(address) }.getOrNull() ?: return false
    val uri = runCatching { Url(uri) }.getOrNull()
    val hosts = listOfNotNull(uri?.host, this.address)
    val ports = listOfNotNull(uri?.port, port)
    return hosts.any { it.equals(saved.host, ignoreCase = true) } && saved.port in ports
}
