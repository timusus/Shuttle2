package com.simplecityapps.shuttle.ui.screens.sources.servers

import com.simplecityapps.mediaprovider.server.QuickConnectAuthentication
import com.simplecityapps.shuttle.model.MediaProviderType
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

enum class QuickConnectAvailability { Available, TurnedOff, NoAnswer }

/**
 * Whether [type]'s server at any URL [typed] might mean offers Quick Connect sign-in. Null, with no network call,
 * for a type without one. [prepare] is given every candidate before any is contacted.
 */
class CheckQuickConnectAvailable @Inject constructor(
    private val authentications: Map<MediaProviderType, QuickConnectAuthentication>,
) {
    suspend operator fun invoke(type: MediaProviderType, typed: String, prepare: (List<String>) -> Unit): QuickConnectAvailability? {
        val authentication = authentications[type] ?: return null
        val answers = contactByScheme(serverAddressCandidates(type, typed), prepare) { addresses ->
            coroutineScope {
                addresses
                    .map { address -> async { runCatching { authentication.isEnabled(address) }.getOrNull() } }
                    .awaitAll()
            }
        }
        return when {
            true in answers -> QuickConnectAvailability.Available
            false in answers -> QuickConnectAvailability.TurnedOff
            else -> QuickConnectAvailability.NoAnswer
        }
    }
}
