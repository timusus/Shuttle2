package com.simplecityapps.shuttle.appinitializers

import android.app.Application
import android.content.Context
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.simplecityapps.shuttle.di.ApplicationContext
import com.simplecityapps.shuttle.sources.DefaultMediaSources
import com.simplecityapps.shuttle.ui.screens.sources.MusicPermission
import dev.zacsweers.metro.Inject

/** The scans the app starts on its own when it's opened: the first one, one after a tag upgrade, and the stale-server sync. */
class LibraryScanInitializer
@Inject
constructor(
    @ApplicationContext private val context: Context,
    private val mediaSources: DefaultMediaSources
) : AppInitializer {
    override fun init(application: Application) {
        mediaSources.scanIfNeverScanned(MusicPermission.isGranted(context))
        mediaSources.rescanIfSongTagsOutdated()

        // Each return to the app brings the servers up to date, at most every few minutes
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) = mediaSources.syncIfStale()
            }
        )
    }
}
