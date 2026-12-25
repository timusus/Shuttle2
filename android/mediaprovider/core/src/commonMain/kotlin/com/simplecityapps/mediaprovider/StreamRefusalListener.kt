package com.simplecityapps.mediaprovider

import com.simplecityapps.shuttle.model.MediaProviderType

/** Told when a server refuses a song's stream, to find out whether the account's session is still good. Never blocks. */
fun interface StreamRefusalListener {
    fun onStreamRefused(provider: MediaProviderType)
}
