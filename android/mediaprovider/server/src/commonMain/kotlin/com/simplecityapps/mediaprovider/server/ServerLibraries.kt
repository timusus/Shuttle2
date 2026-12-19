package com.simplecityapps.mediaprovider.server

import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.persistence.KnownServerLibrary
import com.simplecityapps.shuttle.persistence.SourceStateStore
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days

/**
 * The music libraries [type]'s server has listed, remembered across syncs so one that drops out of a listing is told
 * apart from one that was never there. A library a listing lacks is [unavailable] from the first listing that lacked it
 * until one lists it again, or for [REMOVAL_DELAY], after which it's forgotten and its songs go as removed.
 */
class ServerLibraries(
    private val type: MediaProviderType,
    private val sourceState: SourceStateStore,
    private val clock: Clock
) {
    /** The libraries the last [listed] call lacked, by id to name, that haven't been missing for [REMOVAL_DELAY] yet. */
    val unavailable: Map<String, String>
        get() = sourceState.serverLibraries(type.name).filter { library -> library.missingSince != null }.associate { library -> library.id to library.name }

    /** Notes that the server's listing of music libraries held [libraries], by id to name. */
    fun listed(libraries: Map<String, String>) {
        val now = clock.now()
        val known = sourceState.serverLibraries(type.name)
        val missing =
            known
                .filter { library -> library.id !in libraries }
                .mapNotNull { library ->
                    val since = library.missingSince ?: now
                    library.copy(missingSince = since).takeIf { now - since < REMOVAL_DELAY }
                }
        sourceState.setServerLibraries(type.name, libraries.map { (id, name) -> KnownServerLibrary(id, name) } + missing)
    }

    companion object {
        /** How long a library may be missing from every listing before it's taken as removed. */
        val REMOVAL_DELAY = 14.days
    }
}
