package com.simplecityapps.fakes

import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.ui.shell.PlaylistEditRefusals
import kotlinx.coroutines.flow.MutableSharedFlow

class FakePlaylistEditRefusals : PlaylistEditRefusals {
    override val refused = MutableSharedFlow<MediaProviderType>(extraBufferCapacity = 8)

    fun refuse(type: MediaProviderType) {
        refused.tryEmit(type)
    }
}
