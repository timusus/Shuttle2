package com.simplecityapps.shuttle.settings

import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/** The one-time "Shuttle has a new design" card Home shows to people upgrading from the pre-rewrite 1.0.x app. */
@SingleIn(AppScope::class)
class RedesignNoticeSettings @Inject constructor(
    store: SettingsStore
) {
    val pending = store.preference(Pending)
    val rewriteLaunched = store.preference(RewriteLaunched)

    companion object {
        /** Set once by InstallDefaults on the first launch after the upgrade, cleared when the card is tapped or closed. */
        val Pending = Setting.boolean("redesign_notice_pending", false)

        /** Written by every rewrite launch and never by the old app, so its absence beside a saved version code marks an old-app upgrade. */
        val RewriteLaunched = Setting.boolean("rewrite_launched", false)
    }
}
