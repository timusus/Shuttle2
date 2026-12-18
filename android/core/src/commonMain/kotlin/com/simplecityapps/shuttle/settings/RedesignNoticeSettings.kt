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

    companion object {
        /** Set once by InstallDefaults on the first launch after the upgrade, cleared when the card is tapped or closed. */
        val Pending = Setting.boolean("redesign_notice_pending", false)

        /** The 1.0.x app's codes were 1.0.N + build number (about 10.1 million); the rewrite's are yyMMddNN (26 million and up). */
        private const val FIRST_REWRITE_VERSION_CODE = 20_000_000

        /** Whether [previousVersionCode], saved by the last launch before this one, belongs to the pre-rewrite app. -1 is a new install. */
        fun isPreRewrite(previousVersionCode: Int): Boolean = previousVersionCode in 1 until FIRST_REWRITE_VERSION_CODE
    }
}
