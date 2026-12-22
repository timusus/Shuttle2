package com.simplecityapps.shuttle.analytics

/** What kind of address a sign-in used; the address itself is never sent. */
enum class ConnectionKind(
    val value: String
) {
    LocalHttp("local_http"),
    LocalHttps("local_https"),
    RemoteHttp("remote_http"),
    RemoteHttps("remote_https"),

    /** Plex's relay, which carries the traffic through plex.tv whatever the address looks like. */
    Relay("relay"),
}

/**
 * The [ConnectionKind] of [address] (a URL; a missing scheme counts as http), or null when it has no host or isn't http(s).
 * Local means a private IPv4 range, loopback, link-local, IPv6 unique-local or a `.local` name.
 */
fun connectionKind(address: String): ConnectionKind? {
    val trimmed = address.trim()
    val scheme = if ("://" in trimmed) trimmed.substringBefore("://").lowercase() else "http"
    if (scheme != "http" && scheme != "https") return null
    val authority = trimmed.substringAfter("://").substringBefore('/').substringAfterLast('@')
    val host = when {
        authority.startsWith('[') -> authority.substringAfter('[').substringBefore(']', missingDelimiterValue = "")
        authority.count { it == ':' } >= 2 -> authority
        else -> authority.substringBefore(':')
    }.lowercase()
    if (host.isEmpty()) return null
    val https = scheme == "https"
    return if (isLocalHost(host)) {
        if (https) ConnectionKind.LocalHttps else ConnectionKind.LocalHttp
    } else {
        if (https) ConnectionKind.RemoteHttps else ConnectionKind.RemoteHttp
    }
}

private fun isLocalHost(host: String): Boolean {
    if (host == "localhost" || host.endsWith(".local")) return true
    if (':' in host) return isLocalIpv6(host)
    val octets = host.split('.').map { it.toIntOrNull() }
    if (octets.size != 4 || octets.any { it == null || it !in 0..255 }) return false
    val (a, b) = octets[0]!! to octets[1]!!
    return a == 10 || a == 127 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254)
}

private fun isLocalIpv6(host: String): Boolean {
    if (host == "::1") return true
    val first = host.substringBefore(':').toIntOrNull(16) ?: return false
    // fc00::/7 unique local, fe80::/10 link-local
    return first in 0xfc00..0xfdff || first in 0xfe80..0xfebf
}
