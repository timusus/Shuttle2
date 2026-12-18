package com.simplecityapps.shuttle.appinitializers

import android.app.Application
import com.simplecityapps.shuttle.InstallDefaults
import dev.zacsweers.metro.Inject

class InstallDefaultsInitializer
@Inject
constructor(
    private val installDefaults: InstallDefaults
) : AppInitializer {
    override fun init(application: Application) {
        installDefaults.onLaunch()
    }

    // Before Telemetry (3): its analytics start reads the opt-out this migrates, even in a headless process.
    override fun priority(): Int = 4
}
