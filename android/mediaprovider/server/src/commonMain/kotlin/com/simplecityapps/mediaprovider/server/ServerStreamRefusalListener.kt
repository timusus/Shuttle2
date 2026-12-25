package com.simplecityapps.mediaprovider.server

import com.simplecityapps.mediaprovider.StreamRefusalListener
import com.simplecityapps.shuttle.di.AppCoroutineScope
import com.simplecityapps.shuttle.model.MediaProviderType
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class ServerStreamRefusalListener @Inject constructor(
    private val checks: Map<MediaProviderType, SessionCheck>,
    @AppCoroutineScope private val scope: CoroutineScope
) : StreamRefusalListener {
    override fun onStreamRefused(provider: MediaProviderType) {
        val check = checks[provider] ?: return
        scope.launch { check.check() }
    }
}
