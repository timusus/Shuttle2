package com.simplecityapps.shuttle.ui.screens.sources.servers

import com.simplecityapps.mediaprovider.server.QuickConnectAuthentication
import com.simplecityapps.shuttle.model.MediaProviderType
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * Whether [type]'s server at any URL [typed] might mean supports Quick Connect sign-in. False, with no network call,
 * for a type without one. [prepare] is given every candidate before any is contacted.
 */
class CheckQuickConnectAvailable @Inject constructor(
    private val authentications: Map<MediaProviderType, QuickConnectAuthentication>,
) {
    suspend operator fun invoke(type: MediaProviderType, typed: String, prepare: (List<String>) -> Unit): Boolean {
        val authentication = authentications[type] ?: return false
        return contactByScheme(serverAddressCandidates(type, typed), prepare) { addresses ->
            coroutineScope {
                addresses
                    .map { address -> async { runCatching { authentication.isEnabled(address) }.getOrDefault(false) } }
                    .awaitAll()
            }
        }.any { it }
    }
}
