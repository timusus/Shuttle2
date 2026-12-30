package com.simplecityapps.provider.plex

import com.simplecityapps.mediaprovider.FlowEvent
import com.simplecityapps.mediaprovider.IncrementalMediaProvider
import com.simplecityapps.mediaprovider.MediaImporter
import com.simplecityapps.mediaprovider.MessageProgress
import com.simplecityapps.mediaprovider.PlaylistListing
import com.simplecityapps.mediaprovider.PlaylistUpdateData
import com.simplecityapps.mediaprovider.server.AuthenticatedCredentials
import com.simplecityapps.mediaprovider.server.Page
import com.simplecityapps.mediaprovider.server.ServerLibraries
import com.simplecityapps.mediaprovider.server.ServerSession
import com.simplecityapps.mediaprovider.server.ServerStrings
import com.simplecityapps.mediaprovider.server.atStoredPrecision
import com.simplecityapps.mediaprovider.server.concatenated
import com.simplecityapps.mediaprovider.server.pagedFlow
import com.simplecityapps.mediaprovider.server.withFavouriteChanges
import com.simplecityapps.mediaprovider.server.withPlayedSongs
import com.simplecityapps.mediaprovider.server.withServerSession
import com.simplecityapps.networking.retrofit.NetworkResult
import com.simplecityapps.networking.retrofit.map
import com.simplecityapps.networking.userDescription
import com.simplecityapps.provider.plex.http.ItemsService
import com.simplecityapps.provider.plex.http.Metadata
import com.simplecityapps.provider.plex.http.QueryResult
import com.simplecityapps.shuttle.logging.Logger
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.model.isLosslessCodec
import com.simplecityapps.shuttle.persistence.SourceStateStore
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.lastOrNull
import kotlinx.coroutines.flow.map

class PlexMediaProvider(
    private val strings: ServerStrings,
    private val plexStrings: PlexStrings,
    private val authenticationManager: PlexAuthenticationManager,
    private val itemsService: ItemsService,
    private val clock: Clock,
    sourceState: SourceStateStore
) : IncrementalMediaProvider {
    override val type: MediaProviderType
        get() = MediaProviderType.Plex

    private val logger = Logger.tagged("PlexMediaProvider")

    private val libraries = ServerLibraries(MediaProviderType.Plex, sourceState, clock)

    override val unavailableLibraries: Map<String, String>
        get() = libraries.unavailable

    override fun findSongs(existingSongs: List<Song>): Flow<FlowEvent<List<Song>, MessageProgress>> = findSongs(existingSongs, since = null)

    override fun findSongsChangedSince(
        existingSongs: List<Song>,
        since: Instant
    ): Flow<FlowEvent<List<Song>, MessageProgress>> = findSongs(existingSongs, since)

    /**
     * Every track of every music section, or with [since] only those updated on the server at or after it, plus those
     * of [existingSongs] whose favourite changed on the server: rating a track doesn't change its updatedAt, and those
     * played on the server since (in any client), which doesn't either.
     */
    private fun findSongs(
        existingSongs: List<Song>,
        since: Instant?
    ): Flow<FlowEvent<List<Song>, MessageProgress>> = withServerSession(strings, authenticationManager.credentialStore, authenticationManager.getAddress(), ::authenticate) { address, session ->
        val syncedAt = clock.now().atStoredPrecision()
        when (val sections = musicSections(address, session)) {
            is NetworkResult.Success<List<String>> -> {
                if (sections.body.isEmpty()) {
                    logger.error { "Failed to find a music section" }
                    emit(FlowEvent.Failure(plexStrings.musicLibraryMissing))
                } else {
                    val albumGenres = AlbumGenres(address, session, existingSongs)
                    emitAll(
                        concatenated(
                            sections.body.map { section ->
                                querySongs(address, session, section, since, viewedSince = null, syncedAt, albumGenres)
                                    .map { event -> if (event is FlowEvent.Success) event.withResult(event.result.map { song -> song.copy(serverLibraryId = section) }) else event }
                            }
                        ).map { event ->
                            if (event is FlowEvent.Success && since == null) {
                                logger.info { "Full listing: ${event.result.groupingBy { song -> song.serverLibraryId }.eachCount()} songs by section" }
                            }
                            if (event is FlowEvent.Success && since != null) {
                                event.withResult(event.result.withPlayedSongs(playedSince(address, session, sections.body, since, syncedAt, albumGenres)).withFavouriteChanges(existingSongs, favourites(address, session, sections.body, syncedAt)))
                            } else {
                                event
                            }
                        }
                    )
                }
            }

            is NetworkResult.Failure -> emitSectionsFailure(sections)
        }
    }

    override suspend fun countSongs(): Int? = (
        withServerSession<AuthenticatedCredentials, Int>(strings, authenticationManager.credentialStore, authenticationManager.getAddress(), ::authenticate) { address, session ->
            when (val sections = musicSections(address, session)) {
                is NetworkResult.Success<List<String>> -> {
                    var total = 0
                    for (section in sections.body) {
                        // One track asked for, for the total that comes with it
                        val result = session.request { credentials -> authenticationManager.checkSession(credentials, itemsService.items(url = address, token = credentials.accessToken, section = section, offset = 0, limit = 1)) }
                        val size = (result as? NetworkResult.Success<QueryResult>)?.body?.mediaContainer?.totalSize
                        if (size == null) {
                            logger.warn { "Couldn't count the songs of section $section" }
                            return@withServerSession
                        }
                        total += size
                    }
                    emit(FlowEvent.Success(total))
                }

                is NetworkResult.Failure -> logger.warn { "Couldn't count the songs: ${sections.error.userDescription()}" }
            }
        }.lastOrNull() as? FlowEvent.Success
        )?.result

    override fun findSongPaths(): Flow<FlowEvent<List<String>, MessageProgress>> = withServerSession(strings, authenticationManager.credentialStore, authenticationManager.getAddress(), ::authenticate) { address, session ->
        when (val sections = musicSections(address, session)) {
            is NetworkResult.Success<List<String>> -> emitAll(concatenated(sections.body.map { section -> queryItems(address, session, section, since = null, favouritesOnly = false, viewedSince = null, streams = false) { metadata -> metadata.songPath } }))
            is NetworkResult.Failure -> emitSectionsFailure(sections)
        }
    }

    /** The sections of the server's music libraries, whatever they're called: those of type "artist". */
    private suspend fun musicSections(
        address: String,
        session: ServerSession<AuthenticatedCredentials>
    ): NetworkResult<List<String>> = session.request { credentials -> authenticationManager.checkSession(credentials, itemsService.sections(url = address, token = credentials.accessToken)) }
        .map { result ->
            val music = result.mediaContainer.directories.orEmpty().filter { it.type == "artist" }
            // A listing with no music section fails the sync, so it says nothing about which sections went
            if (music.isNotEmpty()) {
                libraries.listed(music.associate { section -> section.key to (section.title ?: section.key) })
                logger.info { "Music sections: ${music.map { it.key }}, unavailable: ${libraries.unavailable.keys}" }
            }
            music.map { it.key }
        }

    private suspend fun <T> FlowCollector<FlowEvent<T, MessageProgress>>.emitSectionsFailure(failure: NetworkResult.Failure) {
        logger.error(failure.error) { failure.error.userDescription() }
        emit(FlowEvent.Failure(failure.error.userDescription()))
    }

    override fun findPlaylists(existingSongs: List<Song>, knownVersions: Map<String, String>): Flow<FlowEvent<PlaylistListing, MessageProgress>> = withServerSession(strings, authenticationManager.credentialStore, authenticationManager.getAddress(), ::authenticate) { address, session ->
        when (val playlistsResult = session.request { credentials -> authenticationManager.checkSession(credentials, itemsService.playlists(url = address, token = credentials.accessToken)) }) {
            is NetworkResult.Success<QueryResult> -> {
                val songsByPath = existingSongs.associateBy { it.path }
                // Not paged, so the listing holds every audio playlist on the server
                emit(FlowEvent.Success(findSongsForPlaylists(address, session, playlistsResult.body.mediaContainer.metadata.orEmpty(), songsByPath, knownVersions)))
            }

            is NetworkResult.Failure -> {
                logger.error(playlistsResult.error) { playlistsResult.error.userDescription() }
                emit(FlowEvent.Failure(playlistsResult.error.userDescription()))
            }
        }
    }

    /**
     * A playlist per one of [playlists], holding the library songs its items refer to, by path (the track's key, which holds
     * across the server analysing a file again, unlike its media part's key). A playlist whose items
     * fail to load, or come to fewer than the server counts for it, is listed as [unread][PlaylistListing.unread],
     * so the one stored from it is never deleted; the songs a short one did return are still added to it. One whose
     * [playlistVersion] is its version in [knownVersions] isn't read: it's [unchanged][PlaylistListing.unchanged].
     */
    private suspend fun findSongsForPlaylists(
        address: String,
        session: ServerSession<AuthenticatedCredentials>,
        playlists: List<Metadata>,
        songsByPath: Map<String, Song>,
        knownVersions: Map<String, String>
    ): PlaylistListing {
        val found = mutableListOf<PlaylistUpdateData>()
        val unread = mutableSetOf<String>()
        val unchanged = mutableSetOf<String>()
        val versions = mutableMapOf<String, String>()
        for (playlist in playlists) {
            val ratingKey = playlist.ratingKey ?: continue
            val version = playlist.playlistVersion
            if (version != null && knownVersions[ratingKey] == version) {
                unchanged += ratingKey
                versions[ratingKey] = version
                continue
            }
            val event = queryPlaylistItems(address, session, ratingKey).last()
            if (event is FlowEvent.Success) {
                found +=
                    PlaylistUpdateData(
                        mediaProviderType = type,
                        name = playlist.title ?: strings.unknownName,
                        songs = event.result.mapNotNull { item -> songsByPath[item.songPath] },
                        externalId = ratingKey
                    )
            }
            if (event !is FlowEvent.Success || !event.complete) {
                unread += ratingKey
            } else if (version != null) {
                versions[ratingKey] = version
            }
        }
        return PlaylistListing(found, unread, unchanged, versions)
    }

    private fun queryPlaylistItems(
        address: String,
        session: ServerSession<AuthenticatedCredentials>,
        playlist: String
    ): Flow<FlowEvent<List<Metadata>, MessageProgress>> = pagedFlow { offset, limit ->
        session.request { credentials ->
            authenticationManager.checkSession(
                credentials,
                itemsService.playlistItems(
                    url = address,
                    token = credentials.accessToken,
                    playlist = playlist,
                    offset = offset,
                    limit = limit
                )
            )
        }.map { it.toPage() }
    }

    /**
     * The saved session. There's no password to sign in again with: once the server rejects the session, the user signs
     * in again with plex.tv.
     */
    @Suppress("UNUSED_PARAMETER")
    private suspend fun authenticate(address: String): AuthenticatedCredentials? = authenticationManager.getAuthenticatedCredentials()

    /** The tracks in [sections] last played at or after [since], or null if they couldn't be fetched. */
    private suspend fun playedSince(
        address: String,
        session: ServerSession<AuthenticatedCredentials>,
        sections: List<String>,
        since: Instant,
        syncedAt: Instant,
        albumGenres: AlbumGenres
    ): List<Song>? {
        val event = concatenated(sections.map { section -> querySongs(address, session, section, since = null, viewedSince = since, syncedAt, albumGenres) }).last()
        return (event as? FlowEvent.Success)?.result
    }

    /** A section's tracks as songs, those with no genre of their own taking their album's. */
    private fun querySongs(
        address: String,
        session: ServerSession<AuthenticatedCredentials>,
        section: String,
        since: Instant?,
        viewedSince: Instant?,
        syncedAt: Instant,
        albumGenres: AlbumGenres
    ): Flow<FlowEvent<List<Song>, MessageProgress>> = queryItems(address, session, section, since, favouritesOnly = false, viewedSince = viewedSince) { metadata -> metadata.toSong(type, syncedAt) }
        .map { event -> if (event is FlowEvent.Success) event.withResult(albumGenres.fill(section, event.result)) else event }

    /** One sync's album genres, each section's albums listed once and only if a song of it needs them. */
    private inner class AlbumGenres(
        private val address: String,
        private val session: ServerSession<AuthenticatedCredentials>,
        existingSongs: List<Song>
    ) {
        private val sections = mutableMapOf<String, Map<String, List<String>>>()
        private val storedGenres by lazy { existingSongs.associate { song -> song.path to song.genres } }

        suspend fun fill(
            section: String,
            songs: List<Song>
        ): List<Song> {
            if (songs.none { it.needsAlbumGenres }) return songs
            val albums = sections.getOrPut(section) { read(section) }
            // An album the listing didn't return says nothing about its genres, so the stored ones stay
            return songs.map { song -> if (song.needsAlbumGenres) song.copy(genres = albums[song.serverAlbumId] ?: storedGenres[song.path].orEmpty()) else song }
        }

        private val Song.needsAlbumGenres: Boolean
            get() = genres.isEmpty() && serverAlbumId != null

        /** Genres by album ratingKey: empty for a failed listing, partial for a short one. */
        private suspend fun read(section: String): Map<String, List<String>> {
            val event = pagedFlow(key = Metadata::key) { offset, limit ->
                session.request { credentials ->
                    authenticationManager.checkSession(credentials, itemsService.albums(address, credentials.accessToken, section, offset, limit))
                }.map { it.toPage() }
            }.last()
            if (event !is FlowEvent.Success || event.missing > 0) logger.warn { "Couldn't read every album of section $section, keeping the stored genres of the rest" }
            val albums = (event as? FlowEvent.Success)?.result.orEmpty()
            return albums.mapNotNull { album -> album.ratingKey?.let { key -> key to album.genres.map { it.tag } } }.toMap()
        }
    }

    /** When each of the user's favourite tracks in [sections] was favourited, by song path, or null if they couldn't be fetched. */
    private suspend fun favourites(
        address: String,
        session: ServerSession<AuthenticatedCredentials>,
        sections: List<String>,
        syncedAt: Instant
    ): Map<String, Instant>? {
        // Checked again here, so a server that ignored the filter can't make every track a favourite
        val event = concatenated(sections.map { section -> queryItems(address, session, section, since = null, favouritesOnly = true, viewedSince = null, streams = false) { metadata -> metadata.favouritedAt(syncedAt)?.let { metadata.songPath to it } } }).last()
        // A library that failed, or a short list, leaves favourites out, which would read as unfavourited
        return (event as? FlowEvent.Success)?.takeIf { it.failure == null && it.missing == 0 }?.result?.filterNotNull()?.toMap()
    }

    private fun <R> queryItems(
        address: String,
        session: ServerSession<AuthenticatedCredentials>,
        section: String,
        since: Instant?,
        favouritesOnly: Boolean,
        viewedSince: Instant?,
        /** Whether the lossless tracks' bit depths are read: not by a listing that only needs each track's key or rating. */
        streams: Boolean = true,
        convert: (Metadata) -> R
    ): Flow<FlowEvent<List<R>, MessageProgress>> = pagedFlow(key = Metadata::key, convert = convert) { offset, limit ->
        val result = session.request { credentials ->
            authenticationManager.checkSession(
                credentials,
                itemsService.items(
                    url = address,
                    token = credentials.accessToken,
                    section = section,
                    offset = offset,
                    limit = limit,
                    updatedSince = since,
                    favouritesOnly = favouritesOnly,
                    viewedSince = viewedSince
                )
            )
        }
        when (result) {
            is NetworkResult.Success<QueryResult> -> {
                val page = result.body.toPage()
                NetworkResult.Success(if (!streams) page else page.copy(items = withBitDepths(address, session, page.items)))
            }

            is NetworkResult.Failure -> result
        }
    }

    /**
     * [tracks] with the audio streams of those whose codec is lossless, which a listing leaves out, and all their genres.
     * Fetched [BIT_DEPTH_CHUNK_SIZE] to a request; a failed request is logged and leaves its tracks as listed, rather than
     * failing the sync.
     */
    private suspend fun withBitDepths(
        address: String,
        session: ServerSession<AuthenticatedCredentials>,
        tracks: List<Metadata>
    ): List<Metadata> {
        val fullTracks = mutableMapOf<String, Metadata>()
        tracks.filter { track -> isLosslessCodec(track.media.firstOrNull()?.audioCodec) }
            .mapNotNull { track -> track.ratingKey }
            .chunked(BIT_DEPTH_CHUNK_SIZE)
            .forEach { ratingKeys ->
                val result = session.request { credentials ->
                    authenticationManager.checkSession(credentials, itemsService.metadata(address, credentials.accessToken, ratingKeys))
                }
                when (result) {
                    is NetworkResult.Success<QueryResult> -> result.body.mediaContainer.metadata.orEmpty().forEach { full ->
                        val key = full.ratingKey ?: return@forEach
                        fullTracks[key] = full
                    }

                    is NetworkResult.Failure -> logger.error(result.error) { "Failed to read bit depths: ${result.error.userDescription()}" }
                }
            }
        if (fullTracks.isEmpty()) return tracks
        return tracks.map { listed ->
            val full = fullTracks[listed.ratingKey] ?: return@map listed
            val track = listed.copy(genres = full.genres.ifEmpty { listed.genres })
            val trackStreams = full.media.firstOrNull()?.parts?.firstOrNull()?.streams?.takeIf { it.isNotEmpty() } ?: return@map track
            val media = track.media.firstOrNull() ?: return@map track
            val part = media.parts.firstOrNull() ?: return@map track
            track.copy(media = listOf(media.copy(parts = listOf(part.copy(streams = trackStreams)) + media.parts.drop(1))) + track.media.drop(1))
        }
    }
}

/** How many tracks' metadata one request asks for. */
private const val BIT_DEPTH_CHUNK_SIZE = 100

private fun QueryResult.toPage() = Page(mediaContainer.metadata.orEmpty(), mediaContainer.totalSize)
