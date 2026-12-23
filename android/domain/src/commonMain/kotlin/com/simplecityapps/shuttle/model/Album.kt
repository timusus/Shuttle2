package com.simplecityapps.shuttle.model

import kotlin.time.Instant

data class Album(
    val name: String?,
    val albumArtist: String?,
    val artists: List<String>,
    val songCount: Int,
    val duration: Int,
    val year: Int?,
    /** How many times its songs have been played through, all together. */
    val playCount: Int,
    val lastSongPlayed: Instant?,
    val lastSongCompleted: Instant?,
    val groupKey: AlbumGroupKey?,
    val mediaProviders: List<MediaProviderType>,
    // Changes whenever any of the album's songs' artworkVersion does.
    val artworkVersion: String? = null,
    /** When its most recently added song was added; null when none of its songs has a date. */
    val dateAdded: Instant? = null,
    /** The artists whose album it is ([AlbumIdentity.albumArtists]): it's among each one's own albums. */
    val albumArtistKeys: List<AlbumArtistGroupKey> = listOfNotNull(groupKey?.albumArtistGroupKey)
) {
    /** The artist line shown for an album: whose album it is, else its track artists. */
    val displayArtistName: String?
        get() = albumArtist?.takeIf { it.isNotBlank() } ?: friendlyArtistName

    val friendlyArtistName: String?
        by lazy {
            if (artists.isNotEmpty()) {
                if (artists.size == 1) {
                    artists.first()
                } else {
                    artists.groupBy { it.lowercase().removeArticles() }
                        .map { map -> map.value.maxByOrNull { it.length } }
                        .joinToString(", ")
                        .ifEmpty { null }
                }
            } else {
                null
            }
        }
}
