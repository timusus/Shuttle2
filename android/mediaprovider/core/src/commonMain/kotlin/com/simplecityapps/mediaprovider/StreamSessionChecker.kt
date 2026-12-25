package com.simplecityapps.mediaprovider

import com.simplecityapps.shuttle.model.MediaProviderType

/** Asks a server that refused a song's stream whether the account's session is still good, signing it out if not. */
fun interface StreamSessionChecker {
    suspend fun check(provider: MediaProviderType)
}
