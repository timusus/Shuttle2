package com.simplecityapps.provider.emby

import com.simplecityapps.mediaprovider.server.ServerStrings
import com.simplecityapps.mediaprovider.server.mediabrowser.ItemsService
import com.simplecityapps.mediaprovider.server.mediabrowser.MediaBrowserMediaProvider
import com.simplecityapps.shuttle.persistence.SourceStateStore
import kotlin.time.Clock

class EmbyMediaProvider(
    strings: ServerStrings,
    authenticationManager: EmbyAuthenticationManager,
    itemsService: ItemsService,
    clock: Clock,
    sourceState: SourceStateStore
) : MediaBrowserMediaProvider(strings, authenticationManager, itemsService, clock, sourceState)
