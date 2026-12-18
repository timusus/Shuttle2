package com.simplecityapps.shuttle.telemetry

import android.app.Application
import android.content.Context
import com.simplecityapps.shuttle.analytics.InstallMilestones
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/** A prefs file of its own, apart from user settings, so it never travels with a settings backup. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
class PreferencesInstallMilestones @Inject constructor(
    application: Application
) : InstallMilestones {
    private val prefs by lazy { application.getSharedPreferences("analytics_milestones", Context.MODE_PRIVATE) }

    override fun isReported(name: String): Boolean = prefs.getBoolean(name, false)

    override fun markReported(name: String) {
        prefs.edit().putBoolean(name, true).apply()
    }
}
