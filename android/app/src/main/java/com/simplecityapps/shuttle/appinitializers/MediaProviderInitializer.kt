package com.simplecityapps.shuttle.appinitializers

import android.app.Application
import android.content.Context
import com.simplecityapps.mediaprovider.settings.LibrarySettings
import com.simplecityapps.mediaprovider.worker.MediaImportWorker
import com.simplecityapps.shuttle.analytics.MonetisationAnalytics
import com.simplecityapps.shuttle.di.AppCoroutineScope
import com.simplecityapps.shuttle.di.ApplicationContext
import com.simplecityapps.shuttle.di.IoDispatcher
import com.simplecityapps.shuttle.sources.DefaultMediaSources
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Attaches the enabled sources at once, as a worker woken with the process imports from them; schedules the import off main. */
class MediaProviderInitializer
@Inject
constructor(
    @ApplicationContext private val context: Context,
    private val librarySettings: LibrarySettings,
    private val mediaSources: DefaultMediaSources,
    private val monetisationAnalytics: MonetisationAnalytics,
    @AppCoroutineScope private val appCoroutineScope: CoroutineScope,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher
) : AppInitializer {
    override fun init(application: Application) {
        mediaSources.attachEnabled()

        appCoroutineScope.launch(ioDispatcher) {
            librarySettings.migrateRescanFrequency()
            MediaImportWorker.updateWork(
                context = context,
                importFrequency = librarySettings.rescanFrequency.value,
                hasRemoteSource = mediaSources.enabledTypes.value.any { it.remote }
            )
        }
        // Adding the first server, or removing the last, changes whether the daily sync needs a connection
        appCoroutineScope.launch(ioDispatcher) {
            mediaSources.enabledTypes
                .map { types -> types.any { it.remote } }
                .distinctUntilChanged()
                .drop(1)
                .collect { hasRemoteSource ->
                    MediaImportWorker.updateWork(context, librarySettings.rescanFrequency.value, hasRemoteSource)
                }
        }

        appCoroutineScope.launch {
            mediaSources.enabledTypes.collect { types -> monetisationAnalytics.mediaSourcesChanged(types) }
        }
    }
}
