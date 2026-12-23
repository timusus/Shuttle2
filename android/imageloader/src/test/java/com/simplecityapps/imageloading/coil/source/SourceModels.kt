package com.simplecityapps.imageloading.coil.source

import com.simplecityapps.shuttle.model.Album
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.Song

internal fun createAlbum() = Album(
    name = "Album",
    albumArtist = "Artist",
    artists = listOf("Artist"),
    songCount = 1,
    duration = 180_000,
    year = null,
    playCount = 0,
    lastSongPlayed = null,
    lastSongCompleted = null,
    groupKey = null,
    mediaProviders = listOf(MediaProviderType.MediaStore),
    artworkVersion = null
)

internal fun createSong(
    mediaProvider: MediaProviderType,
    externalId: String?,
    path: String = "/music/song.mp3"
) = Song(
    id = 0,
    name = "Song",
    albumArtist = "Artist",
    artists = listOf("Artist"),
    album = "Album",
    track = 1,
    disc = 1,
    duration = 180_000,
    date = null,
    genres = emptyList(),
    path = path,
    size = 0,
    mimeType = "audio/mpeg",
    lastModified = null,
    lastPlayed = null,
    lastCompleted = null,
    playCount = 0,
    playbackPosition = 0,
    blacklisted = false,
    externalId = externalId,
    mediaProvider = mediaProvider,
    lyrics = null,
    grouping = null,
    bitRate = null,
    bitDepth = null,
    sampleRate = null,
    channelCount = null
)
