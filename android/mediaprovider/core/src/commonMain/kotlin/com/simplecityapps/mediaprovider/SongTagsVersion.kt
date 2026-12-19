package com.simplecityapps.mediaprovider

import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.persistence.SourceStateStore

/** Bump when the importer starts storing a tag it didn't before, so stored songs are read again ([songTagsOutdated]). */
const val SONG_TAGS_VERSION = 7

/**
 * The version [type]'s songs must have been imported under: only Subsonic fills the version 6 fields among the
 * remote providers, only local files the version 7 ones, and only Jellyfin, Emby and Plex the version 8 one (a song's
 * server library, which protects it when that library drops out of the listing). Version 8 is asked of those servers
 * alone, so local files aren't read again for it.
 */
fun requiredSongTagsVersion(type: MediaProviderType): Int = when {
    !type.remote -> SONG_TAGS_VERSION
    type == MediaProviderType.Subsonic -> 6
    else -> SONG_TAGS_VERSION + 1
}

/** Whether [type]'s songs were last imported before [requiredSongTagsVersion]: recorded when its import is stored. */
fun SourceStateStore.songTagsOutdated(type: MediaProviderType): Boolean = songTagsVersion(type.name) < requiredSongTagsVersion(type)
