package com.simplecityapps.mediaprovider.repository.songs

import com.simplecityapps.shuttle.model.AlbumGroupKey
import com.simplecityapps.shuttle.model.Song
import kotlin.time.Instant

/** What matching a song by name needs of it: the song itself is read by [id] once a match is chosen. */
data class SongSearchEntry(
    val id: Long,
    val name: String?,
    val album: String?,
    val albumArtist: String?,
    val artists: List<String>,
    val genres: List<String>,
    val albumGroupKey: AlbumGroupKey,
    val favouritedAt: Instant?
)

fun Song.toSearchEntry() = SongSearchEntry(id, name, album, albumArtist, artists, genres, albumGroupKey, favouritedAt)
