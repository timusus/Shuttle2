package com.simplecityapps.fakes

import com.simplecityapps.shuttle.analytics.InstallMilestones

/** Survives a simulated cold start when the next [com.simplecityapps.shuttle.analytics.ActivationAnalytics] is given the same instance. */
class FakeInstallMilestones : InstallMilestones {
    private val reported = mutableSetOf<String>()

    override fun isReported(name: String) = name in reported

    override fun markReported(name: String) {
        reported += name
    }
}
