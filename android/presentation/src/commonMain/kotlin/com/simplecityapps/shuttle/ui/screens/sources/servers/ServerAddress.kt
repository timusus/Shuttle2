package com.simplecityapps.shuttle.ui.screens.sources.servers

import com.simplecityapps.mediaprovider.server.PlexAddressError
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.server.ServerOrigin

/**
 * The server address [typed] as the sign-in uses it: trimmed, `http://` added when it has no scheme, and without
 * trailing slashes. An IPv6 host may come bracketed (`[fe80::1]:8096`) or bare (`fe80::1`, wrapped in brackets here,
 * so it can't carry a port). Null when there's no host to connect to (empty, only a scheme, an unclosed bracket or
 * with a space in it).
 */
fun serverAddress(typed: String): String? {
    val trimmed = typed.trim()
    if (trimmed.any(Char::isWhitespace)) return null
    val scheme = if ("://" in trimmed) trimmed.substringBefore("://") else "http"
    val rest = trimmed.substringAfter("://").trimEnd('/')
    val authority = authorityOf(rest)
    val path = rest.removePrefix(authority)
    val hostAndPort =
        when {
            // Bracketed IPv6, then an optional port
            authority.startsWith('[') -> {
                val host = authority.substringBefore(']', missingDelimiterValue = "").removePrefix("[")
                val afterHost = authority.substringAfter(']', missingDelimiterValue = "")
                authority.takeIf { host.isNotEmpty() && (afterHost.isEmpty() || afterHost.startsWith(':')) }
            }

            // Bare IPv6: no room for a port, so all of it is the host
            authority.count { it == ':' } >= 2 -> "[$authority]"

            else -> authority.takeIf { authority.substringBefore(':').isNotEmpty() }
        }
    return hostAndPort?.let { "$scheme://$it$path" }
}

/** The authority at the start of [rest] (what follows `scheme://`): it ends at the first `/`, `?` or `#`. */
private fun authorityOf(rest: String): String = rest.substringBefore('/').substringBefore('?').substringBefore('#')

/** Whether [address] has a query, fragment or userinfo, none of which a server address may carry. */
fun hasUnsupportedParts(address: String): Boolean = address.any { it == '?' || it == '#' || it == '@' }

/** Whether [typed] names a host the sign-in can connect to: a missing scheme is fine, a bare scheme isn't. */
fun isValidServerAddress(typed: String): Boolean = serverAddress(typed) != null

/**
 * The URLs a [type] server might be at, given what was [typed], best first; empty when it names no usable server.
 * A typed scheme or port is kept. Plex has [plexServerAddress] instead, so it gets the single [serverAddress].
 */
fun serverAddressCandidates(type: MediaProviderType, typed: String): List<String> {
    val address = serverAddress(typed) ?: return emptyList()
    if (type == MediaProviderType.Plex) return listOf(address)
    if (hasUnsupportedParts(address)) return emptyList()
    val rest = address.substringAfter("://")
    val authority = authorityOf(rest)
    val path = rest.removePrefix(authority)
    val hasPort = authority.substringAfterLast(']').substringAfter(':', missingDelimiterValue = "").isNotEmpty()
    val host = if (hasPort) authority else authority.removeSuffix(":")
    val schemes = when {
        "://" in typed -> listOf(address.substringBefore("://").lowercase())

        // Unencrypted is only guessed for a host on the local network
        isLocalAddress(address) -> listOf("https", "http")

        else -> listOf("https")
    }
    // An explicit http:// to the internet is left exactly as typed
    if ("://" in typed && schemes == listOf("http") && !isLocalAddress(address)) return listOf(address)
    return schemes.flatMap { scheme ->
        val ports = if (hasPort) listOf("") else listOfNotNull(defaultServerPort(type, scheme)?.let { ":$it" }, "")
        ports.map { port -> "$scheme://$host$port$path" }
    }.distinct()
}

private fun defaultServerPort(type: MediaProviderType, scheme: String): Int? = when (type) {
    MediaProviderType.Jellyfin, MediaProviderType.Emby -> when (scheme) {
        "https" -> 8920
        "http" -> 8096
        else -> null
    }

    MediaProviderType.Subsonic -> 4533

    else -> null
}

/** What [plexServerAddress] made of what the user typed. */
sealed interface PlexAddressResult {
    /** [address] is a full URL, ready to connect to. */
    data class Valid(val address: String) : PlexAddressResult

    data class Rejected(val error: PlexAddressError) : PlexAddressResult
}

private const val PLEX_DEFAULT_PORT = 32400

/**
 * [typed] (a host, host:port or URL; IPv4, IPv6 or a name) as the full URL to connect to a Plex server at. No scheme
 * is `http://` for a local address and `https://` for any other; no port is `:32400`, except after an explicit
 * `https://` (a reverse proxy on 443). `http://` to a non-local address is rejected as [PlexAddressError.Unencrypted]:
 * the Plex token must not cross the internet unencrypted, and there is no override.
 */
fun plexServerAddress(typed: String): PlexAddressResult {
    val invalid = PlexAddressResult.Rejected(PlexAddressError.Invalid)
    if (hasUnsupportedParts(typed)) return invalid
    val normalised = serverAddress(typed) ?: return invalid
    val explicitScheme = "://" in typed
    val scheme = if (explicitScheme) {
        normalised.substringBefore("://").lowercase()
    } else if (isLocalAddress(normalised)) {
        "http"
    } else {
        "https"
    }
    if (scheme != "http" && scheme != "https") return invalid
    val rest = normalised.substringAfter("://")
    val authority = authorityOf(rest)
    val path = rest.removePrefix(authority)
    val hostEnd = if (authority.startsWith('[')) authority.indexOf(']') + 1 else authority.indexOf(':').takeIf { it >= 0 } ?: authority.length
    val host = authority.substring(0, hostEnd)
    if (!isPlainHost(host.removePrefix("[").removeSuffix("]"))) return invalid
    val typedPort = authority.substring(hostEnd).removePrefix(":")
    if (authority.length > hostEnd && typedPort.toIntOrNull()?.takeIf { it in 1..65535 } == null) return invalid
    val withPort = if (typedPort.isNotEmpty() || (scheme == "https" && explicitScheme)) authority else "$host:$PLEX_DEFAULT_PORT"
    val address = "$scheme://$withPort$path"
    if (scheme == "http" && !isLocalAddress(address)) return PlexAddressResult.Rejected(PlexAddressError.Unencrypted)
    return PlexAddressResult.Valid(address)
}

/**
 * Whether the typed server address names a host on the local network: a
 * private, link-local or CGNAT IPv4 or IPv6 literal (an IPv4 one may also be `::ffff:`-mapped), a `.local`, `.lan`,
 * `.home.arpa` or `.internal` name, or a single-label name such as `nas` (resolved by mDNS or the LAN's DNS).
 * Loopback (`localhost`, 127/8, `::1`) never leaves the device, so it isn't counted. A public name that resolves
 * to a LAN address can't be told apart without a lookup, so it isn't counted either.
 */
fun isLocalAddress(typedAddress: String): Boolean {
    val host = plainHost(typedAddress) ?: return false
    if (':' in host) return isLocalIpv6(host)
    ipv4Octets(host)?.let { return isLocalIpv4(it) }
    val name = host.trimEnd('.')
    if (name.isEmpty() || name == "localhost") return false
    return '.' !in name || LOCAL_SUFFIXES.any { name.endsWith(it) }
}

private val LOCAL_SUFFIXES = listOf(".local", ".lan", ".home.arpa", ".internal")

/** Whether what's sent to [address] can be read on the way: http to a host that is neither local nor this device. */
fun isUnencryptedOverInternet(address: String): Boolean = address.startsWith("http://", ignoreCase = true) && !isLocalAddress(address) && !isLoopbackAddress(address)

private fun isLoopbackAddress(address: String): Boolean {
    val host = plainHost(address) ?: return false
    if (host == "::1" || host.trimEnd('.') == "localhost") return true
    return ((if (':' in host) mappedIpv4(host) else canonicalIpv4(host))?.first()) == 127
}

/** The host of [address] in lower case, without port or brackets; null when clients might not agree on what it names. */
private fun plainHost(address: String): String? {
    val authority = serverAddress(address)?.substringAfter("://")?.let(::authorityOf) ?: return null
    val host = if (authority.startsWith('[')) authority.substringAfter('[').substringBefore(']') else authority.substringBefore(':')
    return host.lowercase().takeIf(::isPlainHost)
}

/**
 * Whether connecting to [address] reaches the local network: [isLocalAddress], or a `192-168-1-2.<hash>.plex.direct`
 * name, which spells out the IPv4 address it resolves to. Says nothing about whether http is acceptable there.
 */
fun connectsToLocalNetwork(address: String): Boolean {
    val plexDirectIp = PLEX_DIRECT.find(address)?.groupValues?.get(1)?.replace('-', '.')
    return isLocalAddress(plexDirectIp ?: address)
}

private val PLEX_DIRECT = Regex("""^(?:https?://)?(\d{1,3}(?:-\d{1,3}){3})\.[0-9a-z]+\.plex\.direct(?=[:/]|$)""", RegexOption.IGNORE_CASE)

// HTTP clients decode, IDN-map or split hosts differently from this parser (`\`, `%2e`, `。`, `0x7f.1`), so only a
// host every parser reads the same way may be judged local or connected to.
private val IPV6_HOST = Regex("[0-9a-f:.]+(%[0-9a-z]+)?", RegexOption.IGNORE_CASE)
private val NAME_HOST = Regex("[a-z0-9.-]+", RegexOption.IGNORE_CASE)
private val NUMERIC_LABEL = Regex("0x[0-9a-f]*|[0-9]+", RegexOption.IGNORE_CASE)

private fun isPlainHost(host: String): Boolean {
    if (':' in host) return IPV6_HOST.matches(host)
    if (!NAME_HOST.matches(host)) return false
    val labels = host.trimEnd('.').split('.')
    // An all-numeric or hex host must be a canonical dotted quad; `2130706433`, `0x8.8.8.8` or `010.0.0.1` aren't
    if (labels.any { NUMERIC_LABEL.matches(it) } && labels.all { NUMERIC_LABEL.matches(it) }) {
        return canonicalIpv4(host.trimEnd('.')) != null
    }
    return labels.none { it.startsWith("0x", ignoreCase = true) && NUMERIC_LABEL.matches(it) }
}

private fun canonicalIpv4(host: String): List<Int>? = ipv4Octets(host)?.takeIf { host.split('.').none { it.length > 1 && it.startsWith('0') } }

private fun ipv4Octets(host: String): List<Int>? {
    val parts = host.split('.')
    if (parts.size != 4) return null
    return parts.map { part -> part.takeIf { it.isNotEmpty() && it.length <= 3 && it.all(Char::isDigit) }?.toInt()?.takeIf { it <= 255 } ?: return null }
}

private fun isLocalIpv4(o: List<Int>): Boolean = when {
    o[0] == 10 -> true
    o[0] == 172 && o[1] in 16..31 -> true
    o[0] == 192 && o[1] == 168 -> true
    o[0] == 169 && o[1] == 254 -> true
    o[0] == 100 && o[1] in 64..127 -> true
    else -> false
}

private fun isLocalIpv6(host: String): Boolean {
    val h = host.substringBefore('%')
    mappedIpv4(h)?.let { return isLocalIpv4(it) }
    val first = h.substringBefore(':').toIntOrNull(16) ?: return false
    // fe80::/10 link-local, fc00::/7 unique local
    return first in 0xfe80..0xfebf || first in 0xfc00..0xfdff
}

/** The IPv4 address inside an IPv4-mapped IPv6 one (`::ffff:192.168.1.5` or `::ffff:c0a8:105`), if it is one. */
private fun mappedIpv4(host: String): List<Int>? {
    val tail = host.removePrefix("::ffff:").takeIf { it != host } ?: return null
    ipv4Octets(tail)?.let { return it }
    val groups = tail.split(':').map { it.toIntOrNull(16)?.takeIf { g -> g in 0..0xffff } ?: return null }
    if (groups.size != 2) return null
    return listOf(groups[0] shr 8, groups[0] and 0xff, groups[1] shr 8, groups[1] and 0xff)
}

/**
 * Whether two server addresses are on the same host, whatever its case. Scheme, port and path don't count: discovery
 * may find a saved server at another of its URLs.
 */
fun isSameServerHost(a: String, b: String): Boolean = originHost(a)?.let { it == originHost(b) } ?: false

private fun originHost(address: String): String? = serverAddress(address)?.let { ServerOrigin.parse(it) }?.host
