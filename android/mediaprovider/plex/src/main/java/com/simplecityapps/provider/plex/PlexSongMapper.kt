package com.simplecityapps.provider.plex

import com.simplecityapps.provider.plex.http.Metadata
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.Song
import kotlin.time.Clock
import kotlinx.datetime.LocalDate

/** Returns null for tracks Plex lists without a playable part, so one bad item can't abort the import. */
internal fun Metadata.toSong(): Song? {
    val firstMedia = media?.firstOrNull()
    val part = firstMedia?.parts?.firstOrNull() ?: return null
    val songDuration = duration ?: firstMedia.duration?.toLong() ?: part.duration?.toLong() ?: 0L
    val albumArtist = grandparentTitle
    return Song(
        id = (guid ?: key).hashCode().toLong(),
        name = title,
        albumArtist = albumArtist,
        artists = listOfNotNull(albumArtist),
        album = parentTitle,
        track = index ?: 0,
        disc = parentIndex ?: 0,
        duration = songDuration.toInt(),
        date = year?.let { LocalDate(it, 1, 1) },
        genres = emptyList(),
        path = "plex://$key",
        size = part.size ?: 0L,
        mimeType = "Audio/*",
        lastModified = Clock.System.now(),
        lastPlayed = null,
        lastCompleted = null,
        playCount = 0,
        playbackPosition = 0,
        blacklisted = false,
        externalId = part.key,
        mediaProvider = MediaProviderType.Plex,
        lyrics = null,
        grouping = null,
        bitRate = firstMedia.bitrate,
        bitDepth = null,
        sampleRate = null,
        channelCount = firstMedia.audioChannels
    )
}
