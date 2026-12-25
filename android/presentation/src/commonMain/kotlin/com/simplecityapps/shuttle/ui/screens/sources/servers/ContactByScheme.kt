package com.simplecityapps.shuttle.ui.screens.sources.servers

import com.simplecityapps.shuttle.server.ServerOrigin

/**
 * Runs [contact] on the [candidates] after [prepare] has saved their headers, returning its results in candidate order.
 * Headers are stored by origin, so when an https and an http candidate share one (a typed port) the http ones go first
 * and the https ones after: each gets the headers it may have, and the https ones are what's left saved.
 */
internal suspend fun <T> contactByScheme(
    candidates: List<String>,
    prepare: (List<String>) -> Unit,
    contact: suspend (List<String>) -> List<T>,
): List<T> {
    val (secure, plain) = candidates.partition { it.startsWith("https://", ignoreCase = true) }
    val secureOrigins = secure.map(ServerOrigin::parse)
    if (plain.none { ServerOrigin.parse(it) in secureOrigins }) {
        prepare(candidates)
        return contact(candidates)
    }
    var securePrepared = false
    try {
        prepare(plain)
        val plainResults = contact(plain)
        prepare(secure)
        securePrepared = true
        return contact(secure) + plainResults
    } finally {
        // Cancelled in between: put back what the http candidates were saved without
        if (!securePrepared) prepare(secure)
    }
}
