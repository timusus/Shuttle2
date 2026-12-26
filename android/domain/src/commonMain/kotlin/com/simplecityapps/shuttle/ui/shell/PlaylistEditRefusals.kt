package com.simplecityapps.shuttle.ui.shell

import com.simplecityapps.shuttle.model.MediaProviderType
import kotlinx.coroutines.flow.Flow

/** The playlist edits a server wouldn't accept, so the shell can tell the listener the change stayed in S2. */
interface PlaylistEditRefusals {
    /** The server that refused, once per playlist; one with nothing collecting it is held until something does. */
    val refused: Flow<MediaProviderType>
}
