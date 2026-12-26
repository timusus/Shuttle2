package com.simplecityapps.shuttle.model

import kotlin.time.Instant
import kotlinx.datetime.LocalDate

data class Song(
    val id: Long,
    val name: String?,
    val albumArtist: String?,
    val artists: List<String>,
    val album: String?,
    val track: Int?,
    val disc: Int?,
    val duration: Int,
    val date: LocalDate?,
    val genres: List<String>,
    val path: String,
    val size: Long,
    val mimeType: String,
    val lastModified: Instant?,
    val lastPlayed: Instant?,
    val lastCompleted: Instant?,
    val playCount: Int,
    val playbackPosition: Int,
    val blacklisted: Boolean,
    val externalId: String? = null,
    val mediaProvider: MediaProviderType,
    val replayGainTrack: Double? = null,
    val replayGainAlbum: Double? = null,
    // What a scan or tag edit reads, for the update to store. The library's songs leave it null, so the whole library's
    // lyrics aren't held in memory: [com.simplecityapps.mediaprovider.repository.songs.SongRepository.loadLyrics]
    // reads one song's.
    val lyrics: String?,
    val grouping: String?,
    val bitRate: Int?,
    val bitDepth: Int?,
    val sampleRate: Int?,
    val channelCount: Int?,
    // The source audio codec (e.g. "alac", "flac"), when the provider's metadata carries one; null when it
    // doesn't (Jellyfin, Emby) or is unknown. Distinct from mimeType/container: a codec the player can't
    // decode can still sit inside an otherwise-playable container, e.g. ALAC in an .m4a.
    val audioCodec: String? = null,
    // Opaque token from the song's provider that changes whenever its artwork does; null when the
    // provider has none. Artwork cache keys include it, so art refreshes on the next sync after a change.
    val artworkVersion: String? = null,
    // The server item whose image stands in for this song's own, when the song has none and a sibling track on its album
    // does; [artworkVersion] is then that item's tag. Null when the song's own item is the one to ask for.
    val artworkItemId: String? = null,
    // When the song was added: the server's date for a remote song, otherwise stamped on first import. Kept through later
    // updates, unlike [lastModified], which moves with every tag edit. Null for a song that isn't in the library, or
    // from a provider that has no date for it.
    val dateAdded: Instant? = null,
    // When the song was made a favourite (the player's heart, or "Add to Favorites"); null when it isn't one.
    val favouritedAt: Instant? = null,
    // The tags as the song's source holds them: [AlbumIdentityRule] groups albums by them. Null where the source has no such value, and for a song not read since they were
    // added (the one-off backfill after the migration to version 50 fills them).
    // The ALBUMARTISTS multi-value tag (a server's album artist list), as written: never split.
    val albumArtists: List<String>? = null,
    // The ARTISTS multi-value tag (a server's artist list), as written. [artists] stays the ARTIST tag split on ';'.
    val artistsTag: List<String>? = null,
    // The raw ARTIST tag, unsplit ("A feat. B"): what a song row will show.
    val artistDisplay: String? = null,
    // The raw ALBUMARTIST tag, unsplit: [albumArtist] keeps only its first artist, and untagged classical credits ("Mahler; Janet Baker, Simon Rattle") read the rest.
    val albumArtistDisplay: String? = null,
    // COMPILATION (Vorbis), TCMP (ID3) or cpil (MP4); null when untagged.
    val compilation: Boolean? = null,
    // MusicBrainz ids: the recording (MUSICBRAINZ_TRACKID), the release, the release group, and the artists.
    val mbTrackId: String? = null,
    val mbAlbumId: String? = null,
    val mbReleaseGroupId: String? = null,
    val mbArtistIds: List<String>? = null,
    val mbAlbumArtistIds: List<String>? = null,
    // A server's own ids for the song's album, artists and album artists (Jellyfin/Emby item ids, Plex rating keys).
    val serverAlbumId: String? = null,
    val serverArtistIds: List<String>? = null,
    val serverAlbumArtistIds: List<String>? = null,
    // The server music library the song was listed in, so a library that drops out of the listing holds its songs back.
    val serverLibraryId: String? = null,
    // The album this song belongs to in its library, as [AlbumIdentityRule] decided it over the library's songs; null for
    // a song read on its own (one being imported, or opened from another app), which is then its album's only song.
    val albumIdentity: AlbumIdentity? = null,
    // Classical metadata; null where the source has no value.
    val composer: String? = null,
    val composerSort: String? = null,
    val conductor: String? = null,
    val arranger: String? = null,
    val work: String? = null,
    val movementName: String? = null,
    val movementNumber: Int? = null,
    val movementTotal: Int? = null,
    // Whether the work and movement are to be shown (SHOWMOVEMENT, shwm).
    val showMovement: Boolean? = null,
    val performers: List<Performer>? = null,
    // [SongCopyMatcher.blockingHash] as stored with the song, so a library groups copies without normalising every tag.
    val copyBlockingHash: Long? = null,
    // The copies of this song across sources, best first and this one among them, when the library merges them.
    val copies: List<Song> = emptyList()
) {
    val isFavourite: Boolean
        get() = favouritedAt != null

    val type: Type
        get() {
            return when {
                path.contains("audiobook", true) || path.endsWith("m4b", true) -> Type.Audiobook
                path.contains("podcast", true) -> Type.Podcast
                else -> Type.Audio
            }
        }

    /** Whether the listener's place in it is kept: any copy is a podcast or audiobook, as a server's path doesn't say. */
    val keepsPlace: Boolean
        get() = type != Type.Audio || copies.any { it.type != Type.Audio }

    /** Where the listener got to, one place for all its copies. */
    val sharedPlace: Int
        get() = copies.ifEmpty { listOf(this) }.sharedPlace()

    /** Whether a podcast or audiobook left at [positionMs] is finished, and so starts over. */
    fun isFinishedAt(positionMs: Int): Boolean = duration > 0 && positionMs >= duration - FINISHED_MS

    /** [albumIdentity], or for a song read on its own, the identity it has as its album's only song. */
    // Memoised in a plain field, not a lazy delegate (an object per song): a song without an identity would otherwise
    // re-resolve it on every read, and artist queries read it for every library song.
    val resolvedAlbumIdentity: AlbumIdentity get() = albumIdentity ?: cachedAlbumIdentity ?: AlbumIdentityRule.resolve(listOf(identityTags)).getValue(id).also { cachedAlbumIdentity = it }

    private var cachedAlbumIdentity: AlbumIdentity? = null

    val albumGroupKey: AlbumGroupKey get() = resolvedAlbumIdentity.groupKey

    /** The album artist as the album's key holds it ("a feat. b", "a, b"): for sorting and album keys, not an artist page. */
    val albumArtistGroupKey: AlbumArtistGroupKey get() = resolvedAlbumIdentity.albumArtistGroupKey

    /** The artists whose album this song's is ([AlbumIdentity.albumArtists]), each an artist page; the first is its primary. */
    val albumArtistKeys: List<AlbumArtistGroupKey> get() = resolvedAlbumIdentity.albumArtistKeys

    /** The artists this song credits, each as the artist page it belongs to ([ArtistCredits]). */
    // Memoised in a plain field: artist queries test every library song (isByArtist), and a lazy delegate costs an
    // object per song. A racing first read only computes the same list twice; copy() starts empty.
    val artistCredits: List<ArtistCredit> get() = cachedArtistCredits ?: ArtistCredits.credits(identityTags, resolvedAlbumIdentity).also { cachedArtistCredits = it }

    private var cachedArtistCredits: List<ArtistCredit>? = null

    enum class Type {
        Audio,
        Audiobook,
        Podcast
    }

    val friendlyArtistName: String?
        get() = when {
            artists.isEmpty() -> null

            artists.size == 1 -> artists.first()

            else ->
                artists.groupBy { it.lowercase().removeArticles() }
                    .map { map -> map.value.maxByOrNull { it.length } }
                    .joinToString(", ")
                    .ifEmpty { null }
        }

    /** A Shuttle (SAF) song, or a MediaStore one, whose [externalId] is its MediaStore row; never a remote provider's. */
    fun canBeDeleted(): Boolean = externalId == null || mediaProvider == MediaProviderType.MediaStore

    /**
     * False for a file opened from another app that isn't in the library: it plays as a transient song with a
     * negative id, so there's no row to save it against (in a playlist, the saved queue, and so on).
     */
    val isInLibrary: Boolean
        get() = id >= 0
}

/** A podcast or audiobook left within this long of its end is finished. */
private const val FINISHED_MS = 5000

/**
 * The place of the most recently played of these copies that holds one: a server sync raises a copy's last play without
 * giving it a place. A copy last played to its end counts even at 0, as one of unknown length stores. With none, the first copy's.
 */
fun List<Song>.sharedPlace(): Int {
    val placed = filter { it.lastPlayed != null && (it.playbackPosition > 0 || it.lastCompleted == it.lastPlayed) }
    return placed.maxByOrNull { it.lastPlayed!! }?.playbackPosition ?: first().playbackPosition
}

/** The tags [AlbumIdentityRule] reads from this song. */
val Song.identityTags: AlbumIdentityTags
    get() = AlbumIdentityTags(
        songId = id,
        album = album,
        albumArtist = albumArtist,
        albumArtists = albumArtists,
        artists = artists,
        compilation = compilation,
        mbAlbumId = mbAlbumId,
        serverAlbumId = serverAlbumId,
        mediaProvider = mediaProvider,
        path = path,
        artistsTag = artistsTag,
        mbArtistIds = mbArtistIds,
        mbAlbumArtistIds = mbAlbumArtistIds,
        serverArtistIds = serverArtistIds,
        serverAlbumArtistIds = serverAlbumArtistIds
    )
