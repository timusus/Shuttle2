package com.simplecityapps.mediaprovider

import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.persistence.SourceStateStore

/** Local files: raise when the importer stores a tag it didn't before or parses one differently, so they're read again. */
private const val LOCAL_SONG_TAGS_VERSION = 10

/** Subsonic: raise only for a change that reaches what Subsonic songs store, so the server isn't synced again for nothing. */
private const val SUBSONIC_SONG_TAGS_VERSION = 6

/** Jellyfin, Emby and Plex: raise only for a change that reaches what their songs store. */
private const val MEDIA_SERVER_SONG_TAGS_VERSION = 8

/** The newest version asked of any source; when it rises, the launch import runs once ([MediaImporter.songTagsOutdated]). */
const val SONG_TAGS_VERSION = LOCAL_SONG_TAGS_VERSION

/** The version [type]'s songs must have been imported under; each group is raised only for changes that reach it. */
fun requiredSongTagsVersion(type: MediaProviderType): Int = when {
    !type.remote -> LOCAL_SONG_TAGS_VERSION
    type == MediaProviderType.Subsonic -> SUBSONIC_SONG_TAGS_VERSION
    else -> MEDIA_SERVER_SONG_TAGS_VERSION
}

/** Whether [type]'s songs were last imported before [requiredSongTagsVersion]: recorded when its import is stored. */
fun SourceStateStore.songTagsOutdated(type: MediaProviderType): Boolean = songTagsVersion(type.name) < requiredSongTagsVersion(type)
