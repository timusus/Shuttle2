package com.simplecityapps.shuttle.ui.screens.sources.servers

import com.simplecityapps.mediaprovider.server.ServerAuthentication
import com.simplecityapps.shuttle.model.MediaProviderType
import dev.zacsweers.metro.Inject

/** Whether [type]'s saved server can't be reached until the user grants local-network access. */
class ServerNeedsLocalNetwork @Inject constructor(
    private val authentications: Map<MediaProviderType, ServerAuthentication>,
    private val localNetworkAccess: LocalNetworkAccess,
) {
    operator fun invoke(type: MediaProviderType): Boolean = authentications[type]?.savedLogin()?.address?.let(localNetworkAccess::needsRequest) == true
}
