package com.simplecityapps.shuttle.appinitializers

import android.app.Application
import com.simplecityapps.shuttle.analytics.ActivationWatcher
import dev.zacsweers.metro.Inject

class ActivationInitializer
@Inject
constructor(
    private val watcher: ActivationWatcher
) : AppInitializer {
    override fun init(application: Application) = watcher.start()
}
