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
}
