package com.simplecityapps.localmediaprovider.local.data.room.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.Performer
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.model.SongCopyMatcher
import kotlin.time.Clock
import kotlin.time.Instant

@Entity(
    tableName = "songs",
    indices = [
        Index(value = ["path", "mediaProvider"], unique = true),
        Index(value = ["mediaProvider", "path"]),
        Index(value = ["lastCompleted"]),
        Index(value = ["dateAdded"]),
        Index(value = ["copyBlockingHash"])
    ]
)
data class SongData(
    @ColumnInfo(name = "name") val name: String?,
    @ColumnInfo(name = "track") val track: Int?,
    @ColumnInfo(name = "disc") val disc: Int?,
    @ColumnInfo(name = "duration") val duration: Int,
    @ColumnInfo(name = "year") val year: Int?,
    @ColumnInfo(name = "genres") val genres: List<String> = emptyList(),
    @ColumnInfo(name = "path") val path: String,
    @ColumnInfo(name = "albumArtist") var albumArtist: String?,
    @ColumnInfo(name = "artists") var artists: List<String> = emptyList(),
    @ColumnInfo(name = "album") var album: String?,
    @ColumnInfo(name = "size") var size: Long,
    @ColumnInfo(name = "mimeType") var mimeType: String,
    @ColumnInfo(name = "lastModified") var lastModified: Instant,
    @ColumnInfo(name = "playbackPosition") var playbackPosition: Int = 0,
    @ColumnInfo(name = "playCount") var playCount: Int = 0,
    @ColumnInfo(name = "lastPlayed") var lastPlayed: Instant? = null,
    @ColumnInfo(name = "lastCompleted") var lastCompleted: Instant? = null,
    @ColumnInfo(name = "blacklisted") var excluded: Boolean = false,
    @ColumnInfo(name = "externalId") var externalId: String? = null,
    @ColumnInfo(name = "mediaProvider") var mediaProvider: MediaProviderType = MediaProviderType.Shuttle,
    @ColumnInfo(name = "replayGainTrack") var replayGainTrack: Double? = null,
    @ColumnInfo(name = "replayGainAlbum") var replayGainAlbum: Double? = null,
    @ColumnInfo(name = "lyrics") var lyrics: String?,
    @ColumnInfo(name = "grouping") var grouping: String?,
    @ColumnInfo(name = "bitRate") var bitRate: Int?,
    @ColumnInfo(name = "bitDepth") var bitDepth: Int?,
    @ColumnInfo(name = "sampleRate") var sampleRate: Int?,
    @ColumnInfo(name = "channelCount") var channelCount: Int?,
    // The source audio codec, when the provider's metadata carries one. See [Song.audioCodec].
    @ColumnInfo(name = "audioCodec") var audioCodec: String? = null,
    @ColumnInfo(name = "artworkVersion") var artworkVersion: String? = null,
    // The server's date for a remote song; for a local one, stamped on first import and carried through rescans and tag
    // edits by the importer's diff. Nullable only so the migration to version 45 could add it without a default: every
    // row has one, backfilled from lastModified.
    @ColumnInfo(name = "dateAdded") var dateAdded: Instant? = null,
    // When the song was made a favourite; null when it isn't one. Left out of [SongDataUpdate], so a rescan or a remote
    // sync keeps it, and written only by [com.simplecityapps.localmediaprovider.local.data.room.dao.SongDataDao.setFavourite].
    @ColumnInfo(name = "favouritedAt") var favouritedAt: Instant? = null,
    // Nullable because the migration to version 50 added the column without a default.
    @ColumnInfo(name = "albumArtists") var albumArtists: List<String>? = null,
    @ColumnInfo(name = "artistsTag") var artistsTag: List<String>? = null,
    @ColumnInfo(name = "artistDisplay") var artistDisplay: String? = null,
    @ColumnInfo(name = "albumArtistDisplay") var albumArtistDisplay: String? = null,
    @ColumnInfo(name = "compilation") var compilation: Boolean? = null,
    @ColumnInfo(name = "mbTrackId") var mbTrackId: String? = null,
    @ColumnInfo(name = "mbAlbumId") var mbAlbumId: String? = null,
    @ColumnInfo(name = "mbReleaseGroupId") var mbReleaseGroupId: String? = null,
    @ColumnInfo(name = "mbArtistIds") var mbArtistIds: List<String>? = null,
    @ColumnInfo(name = "mbAlbumArtistIds") var mbAlbumArtistIds: List<String>? = null,
    @ColumnInfo(name = "serverAlbumId") var serverAlbumId: String? = null,
    @ColumnInfo(name = "serverArtistIds") var serverArtistIds: List<String>? = null,
    @ColumnInfo(name = "serverAlbumArtistIds") var serverAlbumArtistIds: List<String>? = null,
    @ColumnInfo(name = "artworkItemId") var artworkItemId: String? = null,
    // Nullable because the migration to version 59 added the column without a default.
    @ColumnInfo(name = "composer") var composer: String? = null,
    @ColumnInfo(name = "composerSort") var composerSort: String? = null,
    @ColumnInfo(name = "conductor") var conductor: String? = null,
    @ColumnInfo(name = "arranger") var arranger: String? = null,
    @ColumnInfo(name = "work") var work: String? = null,
    @ColumnInfo(name = "movementName") var movementName: String? = null,
    @ColumnInfo(name = "movementNumber") var movementNumber: Int? = null,
    @ColumnInfo(name = "movementTotal") var movementTotal: Int? = null,
    @ColumnInfo(name = "showMovement") var showMovement: Boolean? = null,
    // Each entry is "name", or "name" + [PERFORMER_ROLE_SEPARATOR] + "role": the list column's ';' separator can't split a name.
    @ColumnInfo(name = "performers") var performers: List<String>? = null,
    // Derived from album, disc and track on every write, so a tag edit moves the song to its new block.
    @ColumnInfo(name = "copyBlockingHash") var copyBlockingHash: Long? = copyBlockingHash(album, disc, track),
    @ColumnInfo(name = "serverLibraryId") var serverLibraryId: String? = null
) {
    @PrimaryKey(autoGenerate = true)
    var id: Long = 0
}

fun Song.toSongData(mediaProviderType: MediaProviderType): SongData = SongData(
    name = name,
    track = track,
    disc = disc,
    duration = duration,
    year = date?.year,
    genres = genres,
    path = path,
    albumArtist = albumArtist,
    artists = artists,
    album = album,
    size = size,
    mimeType = mimeType,
    lastModified = lastModified ?: Clock.System.now(),
    playbackPosition = playbackPosition,
    playCount = playCount,
    lastPlayed = lastPlayed,
    lastCompleted = lastCompleted,
    excluded = false,
    externalId = externalId,
    mediaProvider = mediaProviderType,
    replayGainTrack = replayGainTrack,
    replayGainAlbum = replayGainAlbum,
    lyrics = lyrics,
    grouping = grouping,
    bitRate = bitRate,
    bitDepth = bitDepth,
    sampleRate = sampleRate,
    channelCount = channelCount,
    audioCodec = audioCodec,
    artworkVersion = artworkVersion,
    dateAdded = resolvedDateAdded(),
    favouritedAt = favouritedAt,
    albumArtists = albumArtists,
    artistsTag = artistsTag,
    artistDisplay = artistDisplay,
    albumArtistDisplay = albumArtistDisplay,
    compilation = compilation,
    mbTrackId = mbTrackId,
    mbAlbumId = mbAlbumId,
    mbReleaseGroupId = mbReleaseGroupId,
    mbArtistIds = mbArtistIds,
    mbAlbumArtistIds = mbAlbumArtistIds,
    serverAlbumId = serverAlbumId,
    serverArtistIds = serverArtistIds,
    serverAlbumArtistIds = serverAlbumArtistIds,
    artworkItemId = artworkItemId,
    composer = composer,
    composerSort = composerSort,
    conductor = conductor,
    arranger = arranger,
    work = work,
    movementName = movementName,
    movementNumber = movementNumber,
    movementTotal = movementTotal,
    showMovement = showMovement,
    performers = performers?.map { performer -> performer.role?.let { role -> "${performer.name}$PERFORMER_ROLE_SEPARATOR$role" } ?: performer.name },
    serverLibraryId = serverLibraryId
).apply {
    id = this@toSongData.id
}

// The library groups copies with the default matcher, so the stored hash is that matcher's.
private val copyMatcher = SongCopyMatcher()

internal fun copyBlockingHash(
    album: String?,
    disc: Int?,
    track: Int?
): Long? = copyMatcher.blockingHash(album, disc, track)

internal const val PERFORMER_ROLE_SEPARATOR = '\u001F'

fun List<String>.toPerformers(): List<Performer> = map { entry -> Performer(name = entry.substringBefore(PERFORMER_ROLE_SEPARATOR), role = entry.substringAfter(PERFORMER_ROLE_SEPARATOR, "").ifEmpty { null }) }

/**
 * When the song was added: the provider's date (a remote server's) when it has one. Otherwise, when a song first reaches
 * the library, the file's modification time, as the migration to version 45 backfilled for the songs already there, so
 * a first scan doesn't make the whole library "recently added". A date in the future (a wrong clock) counts as now.
 */
private fun Song.resolvedDateAdded(): Instant {
    val now = Clock.System.now()
    val added = dateAdded ?: lastModified ?: return now
    return if (added > now) now else added
}

fun List<Song>.toSongData(mediaProviderType: MediaProviderType): List<SongData> = map { song -> song.toSongData(mediaProviderType) }

/** Every column but `lyrics`, which list queries skip to avoid loading a library's worth of text; a new column must be listed here too. */
const val SONG_COLUMNS =
    "id, name, track, disc, duration, year, genres, path, albumArtist, artists, album, size, mimeType, lastModified, " +
        "playbackPosition, playCount, lastPlayed, lastCompleted, blacklisted, externalId, mediaProvider, " +
        "replayGainTrack, replayGainAlbum, grouping, bitRate, bitDepth, sampleRate, channelCount, audioCodec, " +
        "artworkVersion, dateAdded, favouritedAt, albumArtists, artistsTag, artistDisplay, compilation, mbTrackId, " +
        "mbAlbumId, mbReleaseGroupId, mbArtistIds, mbAlbumArtistIds, serverAlbumId, serverArtistIds, " +
        "serverAlbumArtistIds, artworkItemId, composer, composerSort, conductor, arranger, work, movementName, " +
        "movementNumber, movementTotal, showMovement, performers, albumArtistDisplay, copyBlockingHash, serverLibraryId"

/** [SONG_COLUMNS], each qualified by the `songs` table, for a join. */
const val SONG_COLUMNS_QUALIFIED =
    "songs.id, songs.name, songs.track, songs.disc, songs.duration, songs.year, songs.genres, songs.path, " +
        "songs.albumArtist, songs.artists, songs.album, songs.size, songs.mimeType, songs.lastModified, " +
        "songs.playbackPosition, songs.playCount, songs.lastPlayed, songs.lastCompleted, songs.blacklisted, " +
        "songs.externalId, songs.mediaProvider, songs.replayGainTrack, songs.replayGainAlbum, songs.grouping, " +
        "songs.bitRate, songs.bitDepth, songs.sampleRate, songs.channelCount, songs.audioCodec, songs.artworkVersion, " +
        "songs.dateAdded, songs.favouritedAt, songs.albumArtists, songs.artistsTag, songs.artistDisplay, " +
        "songs.compilation, songs.mbTrackId, songs.mbAlbumId, songs.mbReleaseGroupId, songs.mbArtistIds, " +
        "songs.mbAlbumArtistIds, songs.serverAlbumId, songs.serverArtistIds, songs.serverAlbumArtistIds, songs.artworkItemId, " +
        "songs.composer, songs.composerSort, songs.conductor, songs.arranger, songs.work, songs.movementName, " +
        "songs.movementNumber, songs.movementTotal, songs.showMovement, songs.performers, songs.albumArtistDisplay, songs.copyBlockingHash, songs.serverLibraryId"
