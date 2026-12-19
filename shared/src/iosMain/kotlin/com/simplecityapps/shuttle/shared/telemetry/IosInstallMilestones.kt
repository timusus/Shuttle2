package com.simplecityapps.shuttle.shared.telemetry

import com.simplecityapps.shuttle.analytics.InstallMilestones
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.ContributesBinding
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import platform.Foundation.NSUserDefaults

/** A suite of its own, apart from user settings, so it never travels with a settings backup. */
@SingleIn(AppScope::class)
@ContributesBinding(AppScope::class)
@Inject
class IosInstallMilestones : InstallMilestones {
    private val defaults = NSUserDefaults(suiteName = "analytics_milestones")

    override fun isReported(name: String): Boolean = defaults.boolForKey(name)

    override fun markReported(name: String) {
        defaults.setBool(true, forKey = name)
    }
}
