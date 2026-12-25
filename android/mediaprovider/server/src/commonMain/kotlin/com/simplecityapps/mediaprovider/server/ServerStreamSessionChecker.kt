package com.simplecityapps.mediaprovider.server

import com.simplecityapps.mediaprovider.StreamSessionChecker
import com.simplecityapps.shuttle.model.MediaProviderType
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class ServerStreamSessionChecker @Inject constructor(
    private val checks: Map<MediaProviderType, SessionCheck>
) : StreamSessionChecker {
    override suspend fun check(provider: MediaProviderType) {
        checks[provider]?.check()
    }
}
