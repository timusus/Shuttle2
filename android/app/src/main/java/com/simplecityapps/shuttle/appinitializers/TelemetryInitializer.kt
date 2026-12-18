package com.simplecityapps.shuttle.appinitializers

import android.app.Application
import com.simplecityapps.shuttle.BuildConfig
import com.simplecityapps.shuttle.di.AppCoroutineScope
import com.simplecityapps.shuttle.di.IoDispatcher
import com.simplecityapps.shuttle.telemetry.AnalyticsStartup
import com.simplecityapps.shuttle.telemetry.SentryBreadcrumbTree
import com.simplecityapps.shuttle.telemetry.TelemetryConsentGate
import dev.zacsweers.metro.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Applies the stored crash reporting choice on IO, started first of all the initializers, and schedules the analytics
 * choice for after the first frame ([AnalyticsStartup]).
 */
class TelemetryInitializer
@Inject
constructor(
    private val consentGate: TelemetryConsentGate,
    private val analyticsStartup: AnalyticsStartup,
    @AppCoroutineScope private val scope: CoroutineScope,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher
) : AppInitializer {
    override fun init(application: Application) {
        // SentryAndroid.init does disk and binder work that ANRs cold and headless starts on main; a crash in the
        // few milliseconds before it finishes goes unreported
        scope.launch(ioDispatcher) { consentGate.startCrashReporting() }
        analyticsStartup.schedule(application)

        if (!BuildConfig.DEBUG) {
            Timber.plant(SentryBreadcrumbTree())
        }
    }

    override fun priority(): Int = 3
}
