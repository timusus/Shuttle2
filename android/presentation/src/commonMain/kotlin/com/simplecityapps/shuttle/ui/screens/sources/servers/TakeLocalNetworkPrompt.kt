package com.simplecityapps.shuttle.ui.screens.sources.servers

import com.simplecityapps.shuttle.ui.screens.sources.MediaSources
import com.simplecityapps.shuttle.ui.screens.sources.SourcesSettings
import dev.zacsweers.metro.Inject

/**
 * Whether to ask for local-network access now, for servers set up before it was needed: import and playback never ask.
 * True at most once per install, so a refusal isn't asked again.
 */
class TakeLocalNetworkPrompt @Inject constructor(
    private val mediaSources: MediaSources,
    private val serverNeedsLocalNetwork: ServerNeedsLocalNetwork,
    private val sourcesSettings: SourcesSettings,
) {
    operator fun invoke(): Boolean {
        if (sourcesSettings.localNetworkPermissionAsked.value) return false
        if (mediaSources.enabledTypes.value.none(serverNeedsLocalNetwork::invoke)) return false
        sourcesSettings.localNetworkPermissionAsked.value = true
        return true
    }
}
