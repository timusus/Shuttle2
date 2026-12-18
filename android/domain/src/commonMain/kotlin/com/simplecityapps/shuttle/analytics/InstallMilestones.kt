package com.simplecityapps.shuttle.analytics

/**
 * Activation milestones already reported for this install, kept across launches. Reads and writes are cheap
 * (preferences), but callers must not use them on the main thread.
 */
interface InstallMilestones {
    fun isReported(name: String): Boolean

    fun markReported(name: String)
}
