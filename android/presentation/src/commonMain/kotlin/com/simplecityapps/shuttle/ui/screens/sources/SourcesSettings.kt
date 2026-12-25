package com.simplecityapps.shuttle.ui.screens.sources

import com.simplecityapps.shuttle.settings.Setting
import com.simplecityapps.shuttle.settings.SettingsStore
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn

/** Where the library comes from on this device: the music permission's history and the scanner's folders. */
@SingleIn(AppScope::class)
class SourcesSettings @Inject constructor(
    store: SettingsStore
) {
    val musicPermissionRequested = store.preference(MusicPermissionRequested)
    val localNetworkPermissionAsked = store.preference(LocalNetworkPermissionAsked)
    val excludedFolders = store.preference(ExcludedFolders)
    val extraFolders = store.preference(ExtraFolders)
    val includedFolders = store.preference(IncludedFolders)
    val includedFoldersMigrated = store.preference(IncludedFoldersMigrated)
    val removedFolders = store.preference(RemovedFolders)

    companion object {
        /** Whether the music permission has been asked for, so a later refusal without a rationale reads as permanent. */
        val MusicPermissionRequested = Setting.boolean("music_permission_requested", false)

        /** Whether the launch prompt for local-network access has been shown. */
        val LocalNetworkPermissionAsked = Setting.boolean("local_network_permission_asked", false)

        /** Absolute paths the scanner skips, even inside an included folder. */
        val ExcludedFolders = stringList("scanner_excluded_folders")

        /** SAF tree URIs the scanner walks directly, beside what MediaStore lists. Their grants are persisted. */
        val ExtraFolders = stringList("scanner_extra_folders")

        /** Listed even once their grant is revoked outside the app, so Sources can flag them. */
        val IncludedFolders = stringList("scanner_included_folders")

        /**
         * Whether the SAF grants held before [IncludedFolders] existed have been carried into it. Adopted once, so a
         * grant taken or left behind later never becomes an include by itself, and an emptied list stays empty.
         */
        val IncludedFoldersMigrated = Setting.boolean("scanner_included_folders_migrated", false)

        /** Included or extra trees the user removed and hasn't added again, so the scanner drops the old songs in them. */
        val RemovedFolders = stringList("scanner_removed_folders")

        private fun stringList(key: String): Setting<List<String>> = Setting.string(
            key = key,
            default = emptyList(),
            decode = { value -> value.split('\n').filter { it.isNotEmpty() } },
            encode = { value -> value.joinToString("\n") }
        )
    }
}
