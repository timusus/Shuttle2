package com.simplecityapps.provider.plex

import com.simplecityapps.mediaprovider.ClientIdentity
import com.simplecityapps.mediaprovider.FlowEvent
import com.simplecityapps.mediaprovider.MessageProgress
import com.simplecityapps.mediaprovider.PlaylistListing
import com.simplecityapps.mediaprovider.PlaylistUpdateData
import com.simplecityapps.mediaprovider.server.AuthenticatedCredentials
import com.simplecityapps.mediaprovider.server.FixtureServer
import com.simplecityapps.mediaprovider.server.ServerCredentialStore
import com.simplecityapps.networking.createHttpClient
import com.simplecityapps.provider.plex.http.ItemsService
import com.simplecityapps.provider.plex.http.UserService
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import com.simplecityapps.shuttle.persistence.SecurePreferenceManager
import com.simplecityapps.shuttle.persistence.SourceStateStore
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest

/** The Plex sync engine against a fixture server serving JSON fixtures in the server's response shape (#575). */
class PlexMediaProviderTest {
    private val server = FixtureServer("plex")

    private val client = createHttpClient(server.engine)

    private val credentialStore = ServerCredentialStore(SecurePreferenceManager(InMemoryKeyValueStore()), "plex")

    private val authenticationManager =
        PlexAuthenticationManager(
            userService = UserService(client),
            credentialStore = credentialStore,
            clientIdentity = ClientIdentity(id = "device-1", clientName = "Shuttle2.0", version = "2026.09.26", deviceName = "Pixel")
        )

    private val syncTime = Instant.parse("2026-10-04T09:00:00Z")
    private val provider = PlexMediaProvider(
        TestServerStrings,
        TestPlexStrings,
        authenticationManager,
        ItemsService(client),
        object : Clock {
            override fun now() = syncTime
        },
        SourceStateStore(InMemoryKeyValueStore())
    )

    @AfterTest
    fun tearDown() {
        server.close()
    }

    // Songs

    @Test
    fun `songs are read from the user's music library`() {
        signedIn()
        server.respond(SECTIONS, "sections.json")
        server.respond(ITEMS, "songs.json")

        val songs = sync()

        songs.map { it.name } shouldContainExactly listOf("Opening", "Duet", "B-Side")
        with(songs.first()) {
            externalId shouldBe "/library/parts/1/file.mp3"
            path shouldBe "plex:///library/metadata/1"
            mediaProvider shouldBe MediaProviderType.Plex
            album shouldBe "First Album"
            albumArtist shouldBe "Artist One"
        }
    }

    @Test
    fun `the sync finds the music section - then asks it for tracks with the session token`() {
        signedIn()
        server.respond(SECTIONS, "sections.json")
        server.respond(ITEMS, "songs.json")

        sync()

        server.requestsTo(SECTIONS).single().headers["X-Plex-Token"] shouldBe "token-1"
        val request = server.requestsTo(ITEMS).single()
        request.url.parameters["X-Plex-Container-Start"] shouldBe "0"
        request.url.parameters["X-Plex-Container-Size"] shouldBe "500"
        request.headers["X-Plex-Token"] shouldBe "token-1"
    }

    @Test
    fun `a music library with any name is synced`() {
        signedIn()
        server.respond(SECTIONS, "sections_renamed_music.json")
        server.respond(ITEMS, "songs.json")

        sync().map { it.name } shouldContainExactly listOf("Opening", "Duet", "B-Side")
    }

    @Test
    fun `every music library is synced - and the songs come as one result`() {
        signedIn()
        server.respond(SECTIONS, "sections_two_music.json")
        server.respond(ITEMS, "songs.json")
        server.respond("/library/sections/4/all", "songs_second_library.json")

        val events = provider.findSongs(emptyList()).events()

        events.filterIsInstance<FlowEvent.Success<*>>().size shouldBe 1
        events.last().shouldBeInstanceOf<FlowEvent.Success<List<Song>>>().result.map { it.name } shouldContainExactly
            listOf("Opening", "Duet", "B-Side", "Second Library Song")
        server.requestsTo("/library/sections/1/all").shouldBeEmpty()
    }

    @Test
    fun `a music section that drops out of the listing is unavailable - by name - until it's listed again`() {
        signedIn()
        server.respond(SECTIONS, "sections_two_music.json")
        server.respond(ITEMS, "songs.json")
        server.respond("/library/sections/4/all", "songs_second_library.json")
        sync()
        provider.unavailableLibraries shouldBe emptyMap()

        server.respond(SECTIONS, "sections_renamed_music.json")
        sync()

        provider.unavailableLibraries shouldBe mapOf("4" to "Audio")

        server.respond(SECTIONS, "sections_two_music.json")
        sync()

        provider.unavailableLibraries shouldBe emptyMap()
    }

    @Test
    fun `a failing second library still lists the first and reports the failure`() {
        signedIn()
        server.respond(SECTIONS, "sections_two_music.json")
        server.respond(ITEMS, "songs.json")
        server.respond("/library/sections/4/all", code = 500)

        val last = provider.findSongs(emptyList()).events().last()

        last.shouldBeInstanceOf<FlowEvent.Success<List<Song>>>()
        last.result.map { it.name } shouldContainExactly listOf("Opening", "Duet", "B-Side")
        last.failure.shouldNotBeNull()
    }

    @Test
    fun `every library failing fails the sync`() {
        signedIn()
        server.respond(SECTIONS, "sections_two_music.json")
        server.respond(ITEMS, code = 500)
        server.respond("/library/sections/4/all", code = 500)

        provider.findSongs(emptyList()).events().last().shouldBeInstanceOf<FlowEvent.Failure>()
    }

    @Test
    fun `an empty library syncs to no songs`() {
        signedIn()
        server.respond(SECTIONS, "sections.json")
        server.respond(ITEMS, "empty.json")

        sync().shouldBeEmpty()
    }

    @Test
    fun `a server with no music section fails the sync`() {
        signedIn()
        server.respond(SECTIONS, "sections_no_music.json")

        val events = provider.findSongs(emptyList()).events()

        events.last().shouldBeInstanceOf<FlowEvent.Failure>().message shouldBe
            TestPlexStrings.musicLibraryMissing
        server.requestsTo(ITEMS).shouldBeEmpty()
    }

    @Test
    fun `a failed sections request fails the sync with the server's error`() {
        signedIn()
        server.respond(SECTIONS, code = 500)

        val events = provider.findSongs(emptyList()).events()

        events.last().shouldBeInstanceOf<FlowEvent.Failure>().message shouldBe "A server error occurred. (500)"
    }

    @Test
    fun `a failed items request fails the sync with the server's error`() {
        signedIn()
        server.respond(SECTIONS, "sections.json")
        server.respond(ITEMS, code = 500)

        val events = provider.findSongs(emptyList()).events()

        events.last().shouldBeInstanceOf<FlowEvent.Failure>().message shouldBe "A server error occurred. (500)"
    }

    @Test
    fun `a session the server rejects signs out and fails the sync with the server's error`() {
        signedIn()
        server.respond(SECTIONS, code = 401)

        val events = provider.findSongs(emptyList()).events()

        events.last().shouldBeInstanceOf<FlowEvent.Failure>().message shouldBe "An error occurred. (401)"
        authenticationManager.getAuthenticatedCredentials().shouldBeNull()
        server.requestsTo(ITEMS).shouldBeEmpty()
    }

    @Test
    fun `a session the server rejects mid-sync signs out`() {
        signedIn()
        server.respond(SECTIONS, "sections.json")
        server.respond(ITEMS, code = 401)

        provider.findSongs(emptyList()).events().last().shouldBeInstanceOf<FlowEvent.Failure>()

        authenticationManager.getAuthenticatedCredentials().shouldBeNull()
    }

    // Playlists

    @Test
    fun `playlists hold the library songs their items refer to - in playlist order`() {
        signedIn()
        server.respond(SECTIONS, "sections.json")
        server.respond(ITEMS, "songs.json")
        server.respond(PLAYLISTS, "playlists.json")
        server.respond("/playlists/11/items", "playlist_11_items.json")
        server.respond("/playlists/12/items", "empty.json")
        val library = sync()

        val playlists = syncPlaylists(library)

        playlists.map { it.externalId } shouldContainExactly listOf("11", "12")
        with(playlists.first()) {
            name shouldBe "Road Trip"
            mediaProviderType shouldBe MediaProviderType.Plex
            songs.map { it.name } shouldContainExactly listOf("B-Side", "Opening")
        }
        playlists.last().songs.shouldBeEmpty()
    }

    @Test
    fun `playlist items are matched to library songs by track - not by the file the track was last read from`() {
        signedIn()
        server.respond(SECTIONS, "sections.json")
        server.respond(ITEMS, "songs.json")
        server.respond(PLAYLISTS, "playlists.json")
        server.respond("/playlists/11/items", "playlist_11_items.json")
        server.respond("/playlists/12/items", "empty.json")
        // The files replaced since the library was stored (new parts, so new part keys), and a song of another track that
        // was last read from the file playlist item 999 now names
        val library =
            sync().map { song -> song.copy(externalId = "/library/parts/old-${song.name}/file.flac") } +
                sync().first().copy(name = "Another Track", path = "plex:///library/metadata/42", externalId = "/library/parts/999/file.mp3")

        val playlists = syncPlaylists(library)

        playlists.first().songs.map { it.name } shouldContainExactly listOf("B-Side", "Opening")
    }

    @Test
    fun `playlists are the server's audio playlists - asked for with the session token`() {
        signedIn()
        server.respond(PLAYLISTS, "playlists.json")
        server.respond("/playlists/11/items", "playlist_11_items.json")
        server.respond("/playlists/12/items", "empty.json")

        syncPlaylists(emptyList())

        val request = server.requestsTo(PLAYLISTS).single()
        request.url.parameters["playlistType"] shouldBe "audio"
        request.headers["X-Plex-Token"] shouldBe "token-1"
        server.requestsTo("/playlists/11/items").single().url.parameters["X-Plex-Container-Size"] shouldBe "500"
    }

    @Test
    fun `a playlist whose items fail to load is listed as unread - not taken as gone from the server`() {
        signedIn()
        server.respond(PLAYLISTS, "playlists.json")
        server.respond("/playlists/11/items", code = 500)
        server.respond("/playlists/12/items", "empty.json")

        val listing = syncListing(emptyList())

        listing.result.playlists.map { it.externalId } shouldContainExactly listOf("12")
        listing.result.unread shouldBe setOf("11")
        listing.complete shouldBe true
    }

    @Test
    fun `a playlist read in full is listed with its version - one the server sent none for has none`() {
        signedIn()
        server.respond(PLAYLISTS, "playlists_versioned.json")
        server.respond("/playlists/11/items", "playlist_11_items.json")
        server.respond("/playlists/12/items", "empty.json")

        val listing = syncListing(emptyList())

        listing.result.versions shouldBe mapOf("11" to "1759300000/3")
        listing.result.unchanged.shouldBeEmpty()
    }

    @Test
    fun `a playlist whose version is the known one isn't read - and one whose version changed is`() {
        signedIn()
        server.respond(PLAYLISTS, "playlists_versioned.json")
        server.respond("/playlists/11/items", "playlist_11_items.json")
        server.respond("/playlists/12/items", "empty.json")

        val unchanged = provider.findPlaylists(emptyList(), mapOf("11" to "1759300000/3")).events().last().shouldBeInstanceOf<FlowEvent.Success<PlaylistListing>>().result
        unchanged.unchanged shouldBe setOf("11")
        unchanged.versions shouldBe mapOf("11" to "1759300000/3")
        unchanged.playlists.map { it.externalId } shouldContainExactly listOf("12")
        server.requestsTo("/playlists/11/items").shouldBeEmpty()

        val changed = provider.findPlaylists(emptyList(), mapOf("11" to "1759300000/2")).events().last().shouldBeInstanceOf<FlowEvent.Success<PlaylistListing>>().result
        changed.unchanged.shouldBeEmpty()
        changed.playlists.map { it.externalId } shouldContainExactly listOf("11", "12")
        server.requestsTo("/playlists/11/items").size shouldBe 1
    }

    @Test
    fun `a playlist that fails to load keeps no version - so it is read again next time`() {
        signedIn()
        server.respond(PLAYLISTS, "playlists_versioned.json")
        server.respond("/playlists/11/items", code = 500)
        server.respond("/playlists/12/items", "empty.json")

        syncListing(emptyList()).result.versions shouldBe emptyMap()
    }

    @Test
    fun `a failed playlists request fails the sync with the server's error`() {
        signedIn()
        server.respond(PLAYLISTS, code = 500)

        provider.findPlaylists(emptyList()).events().last().shouldBeInstanceOf<FlowEvent.Failure>().message shouldBe "A server error occurred. (500)"
    }

    // Paging

    @Test
    fun `a library larger than a page is fetched page by page`() {
        signedIn()
        server.respond(SECTIONS, "sections.json")
        server.respond(ITEMS, "songs_page_1.json", query = mapOf("X-Plex-Container-Start" to "0"))
        server.respond(ITEMS, "songs_page_2.json", query = mapOf("X-Plex-Container-Start" to "500"))

        val songs = sync()

        songs.size shouldBe 502
        songs.map { it.externalId }.let { ids -> ids.take(2) + ids.takeLast(2) } shouldContainExactly
            listOf("/library/parts/1/file.mp3", "/library/parts/2/file.mp3", "/library/parts/3/file.mp3", "/library/parts/4/file.mp3")
        server.requestsTo(ITEMS).map { it.url.parameters["X-Plex-Container-Start"] to it.url.parameters["X-Plex-Container-Size"] } shouldContainExactly
            listOf("0" to "500", "500" to "2")
    }

    @Test
    fun `paging reports progress through the library`() {
        signedIn()
        server.respond(SECTIONS, "sections.json")
        server.respond(ITEMS, "songs_page_1.json", query = mapOf("X-Plex-Container-Start" to "0"))
        server.respond(ITEMS, "songs_page_2.json", query = mapOf("X-Plex-Container-Start" to "500"))

        val progress = provider.findSongs(emptyList()).events().filterIsInstance<FlowEvent.Progress<*, MessageProgress>>()

        progress.mapNotNull { it.data.progress }.map { it.progress to it.total } shouldContainExactly listOf(500 to 502, 502 to 502)
    }

    // Authentication

    @Test
    fun `a rejected sign-in fails the sync without querying the library`() {
        credentialStore.address = server.address

        val events = provider.findSongs(emptyList()).events()

        events.last().shouldBeInstanceOf<FlowEvent.Failure>().message shouldBe TestServerStrings.authenticationError
        server.requests.shouldBeEmpty()
    }

    @Test
    fun `no server address fails the sync`() {
        provider.findSongs(emptyList()).events().single().shouldBeInstanceOf<FlowEvent.Failure>().message shouldBe
            TestServerStrings.addressMissing
    }

    @Test
    fun `an incremental sync asks only for the items changed since it`() {
        signedIn()
        server.respond(SECTIONS, "sections.json")
        server.respond(ITEMS, "songs.json")

        provider.findSongsChangedSince(emptyList(), Instant.parse("2026-10-01T08:00:00Z")).events().last().shouldBeInstanceOf<FlowEvent.Success<List<Song>>>()

        server.requestsTo(ITEMS).filter { it.url.parameters["userRating"] == null && it.url.parameters["lastViewedAt>>"] == null }.single().url.parameters["updatedAt>>"] shouldBe
            "${Instant.parse("2026-10-01T08:00:00Z").epochSeconds - 1}"
    }

    @Test
    fun `an incremental sync brings the tracks rated 5 stars or unrated since - which don't count as a change to the song`() {
        signedIn()
        server.respond(SECTIONS, "sections.json")
        server.respond(ITEMS, "songs.json")
        val stored = sync().map { song -> if (song.name == "Opening") song.copy(favouritedAt = Instant.parse("2026-09-01T00:00:00Z")) else song }
        server.respond(ITEMS, "empty.json")
        server.respond(ITEMS, "favourites.json", query = mapOf("userRating" to "10"))

        val songs = provider.findSongsChangedSince(stored, Instant.parse("2026-10-01T08:00:00Z")).events().last().shouldBeInstanceOf<FlowEvent.Success<List<Song>>>().result

        // B-Side, rated 6, is in the reply as a server ignoring the filter would send it, and stays unfavourited
        songs.associate { song -> song.name to song.favouritedAt } shouldBe mapOf("Opening" to null, "Duet" to Instant.fromEpochSeconds(1_759_305_600))
        server.requestsTo(ITEMS).single { it.url.parameters["userRating"] == "10" }.url.parameters["sort"] shouldBe "addedAt,titleSort"
    }

    @Test
    fun `a favourite the server gives no rating time is favourited from the start of the sync`() {
        signedIn()
        server.respond(SECTIONS, "sections.json")
        server.respond(ITEMS, "songs.json")
        val stored = sync()
        server.respond(ITEMS, "empty.json")
        server.respond(ITEMS, "favourites_unstamped.json", query = mapOf("userRating" to "10"))

        val songs = provider.findSongsChangedSince(stored, Instant.parse("2026-10-01T08:00:00Z")).events().last().shouldBeInstanceOf<FlowEvent.Success<List<Song>>>().result

        songs.single { it.name == "Duet" }.favouritedAt shouldBe syncTime
    }

    @Test
    fun `an incremental sync brings the tracks played since - asked for with a second's margin`() {
        signedIn()
        server.respond(SECTIONS, "sections.json")
        server.respond(ITEMS, "songs.json")
        val stored = sync()
        val since = Instant.parse("2026-10-01T08:00:00Z")
        server.respond(ITEMS, "empty.json")
        server.respond(ITEMS, "played.json", query = mapOf("lastViewedAt>>" to "${since.epochSeconds - 1}"))

        val songs = provider.findSongsChangedSince(stored, since).events().last().shouldBeInstanceOf<FlowEvent.Success<List<Song>>>().result

        songs.map { song -> song.name } shouldContainExactly listOf("Duet")
        songs.single().playCount shouldBe 3
        songs.single().lastPlayed shouldBe Instant.fromEpochSeconds(1_759_400_000)
    }

    @Test
    fun `an incremental sync whose played tracks fail to load leaves the plays as they are`() {
        signedIn()
        server.respond(SECTIONS, "sections.json")
        server.respond(ITEMS, "songs.json")
        val stored = sync()
        server.respond(ITEMS, "empty.json")
        server.respond(ITEMS, code = 500, query = mapOf("lastViewedAt>>" to "${Instant.parse("2026-10-01T08:00:00Z").epochSeconds - 1}"))

        provider.findSongsChangedSince(stored, Instant.parse("2026-10-01T08:00:00Z")).events().last().shouldBeInstanceOf<FlowEvent.Success<List<Song>>>().result.shouldBeEmpty()
    }

    @Test
    fun `an incremental sync whose favourites come up short of the server's total leaves them as they are`() {
        signedIn()
        server.respond(SECTIONS, "sections.json")
        server.respond(ITEMS, "songs.json")
        val stored = sync().map { song -> if (song.name == "Opening") song.copy(favouritedAt = Instant.parse("2026-09-01T00:00:00Z")) else song }
        server.respond(ITEMS, "empty.json")
        server.respond(ITEMS, "favourites_short.json", query = mapOf("userRating" to "10"))

        provider.findSongsChangedSince(stored, Instant.parse("2026-10-01T08:00:00Z")).events().last().shouldBeInstanceOf<FlowEvent.Success<List<Song>>>().result.shouldBeEmpty()
    }

    @Test
    fun `an incremental sync whose favourites fail to load leaves them as they are`() {
        signedIn()
        server.respond(SECTIONS, "sections.json")
        server.respond(ITEMS, "songs.json")
        val stored = sync()
        server.respond(ITEMS, "empty.json")
        server.respond(ITEMS, code = 500, query = mapOf("userRating" to "10"))

        provider.findSongsChangedSince(stored, Instant.parse("2026-10-01T08:00:00Z")).events().last().shouldBeInstanceOf<FlowEvent.Success<List<Song>>>().result.shouldBeEmpty()
    }

    @Test
    fun `a full sync asks for every item whenever it changed`() {
        signedIn()
        server.respond(SECTIONS, "sections.json")
        server.respond(ITEMS, "songs.json")

        sync()

        server.requestsTo(ITEMS).single().url.parameters["updatedAt>>"] shouldBe null
    }

    // Bit depth

    @Test
    fun `a lossless track gets its bit depth from a batched metadata request - a lossy one is never asked for`() {
        signedIn()
        server.respond(SECTIONS, "sections.json")
        server.respond(ITEMS, "songs_flac_mp3.json")
        server.respond("/library/metadata/21", "metadata_21.json")

        val songs = sync()

        songs.map { it.bitDepth } shouldContainExactly listOf(24, null)
        server.requests.filter { it.url.encodedPath.startsWith("/library/metadata/") }.map { it.url.encodedPath } shouldContainExactly listOf("/library/metadata/21")
    }

    @Test
    fun `a failed bit depth request leaves the songs without one`() {
        signedIn()
        server.respond(SECTIONS, "sections.json")
        server.respond(ITEMS, "songs_flac_mp3.json")
        server.respond("/library/metadata/21", code = 500)

        val songs = sync()

        songs.map { it.name } shouldContainExactly listOf("Hi-Res", "Lossy")
        songs.map { it.bitDepth } shouldContainExactly listOf(null, null)
    }

    @Test
    fun `lossless tracks share one metadata request and each takes the bit depth of its own ratingKey`() {
        signedIn()
        server.respond(SECTIONS, "sections.json")
        server.respond(ITEMS, "songs_two_flac.json")
        server.respond("/library/metadata/31,32", "metadata_31_32.json")

        val songs = sync()

        songs.map { it.bitDepth } shouldContainExactly listOf(24, 16)
        metadataRequests() shouldContainExactly listOf("/library/metadata/31,32")
    }

    @Test
    fun `more lossless tracks than a chunk hold are asked for in more than one request`() {
        signedIn()
        server.respond(SECTIONS, "sections.json")
        server.respond(ITEMS, "songs_101_flac.json")
        server.respond("/library/metadata/${(1..100).joinToString(",")}", "empty.json")
        server.respond("/library/metadata/101", "metadata_101.json")

        val songs = sync()

        metadataRequests() shouldContainExactly listOf("/library/metadata/${(1..100).joinToString(",")}", "/library/metadata/101")
        songs.map { it.bitDepth } shouldBe List(100) { null } + 24
    }

    @Test
    fun `a failed chunk leaves its tracks without a bit depth while the other chunks keep theirs`() {
        signedIn()
        server.respond(SECTIONS, "sections.json")
        server.respond(ITEMS, "songs_101_flac.json")
        server.respond("/library/metadata/${(1..100).joinToString(",")}", code = 500)
        server.respond("/library/metadata/101", "metadata_101.json")

        val songs = sync()

        songs.size shouldBe 101
        songs.map { it.bitDepth } shouldBe List(100) { null } + 24
    }

    private fun metadataRequests() = server.requests.map { it.url.encodedPath }.filter { it.startsWith("/library/metadata/") }

    // Genres

    @Test
    fun `a track has its own genres - else its album's - else none`() {
        genreLibrary()

        val songs = sync()

        songs.map { it.genres } shouldBe listOf(listOf("Pop/Rock"), listOf("Jazz"), emptyList())
        val request = server.requestsTo(ITEMS).single { it.url.parameters["type"] == "9" }
        request.url.parameters["sort"] shouldBe "addedAt,titleSort"
        request.url.parameters["X-Plex-Container-Size"] shouldBe "500"
    }

    @Test
    fun `an album with no genre in a complete listing clears the stored ones`() {
        genreLibrary()
        val stored = sync().map { it.copy(genres = listOf("Stale")) }

        val songs = provider.findSongs(stored).events().last().shouldBeInstanceOf<FlowEvent.Success<List<Song>>>().result

        songs.map { it.genres } shouldBe listOf(listOf("Pop/Rock"), listOf("Jazz"), emptyList())
    }

    @Test
    fun `albums larger than a page are read page by page`() {
        genreLibrary()
        server.respond(ITEMS, "albums_page_1.json", query = mapOf("type" to "9", "X-Plex-Container-Start" to "0"))
        server.respond(ITEMS, "albums_page_2.json", query = mapOf("type" to "9", "X-Plex-Container-Start" to "500"))

        sync().map { it.genres } shouldBe listOf(listOf("Pop/Rock"), listOf("Jazz"), listOf("Folk"))
    }

    @Test
    fun `a failed album listing keeps the stored genres and the sync succeeds`() {
        genreLibrary()
        val stored = sync().map { it.copy(genres = listOf("Stored")) }
        server.respond(ITEMS, code = 500, query = mapOf("type" to "9"))

        val event = provider.findSongs(stored.drop(1)).events().last().shouldBeInstanceOf<FlowEvent.Success<List<Song>>>()

        event.failure.shouldBeNull()
        event.missing shouldBe 0
        event.result.map { it.genres } shouldBe listOf(listOf("Pop/Rock"), listOf("Stored"), listOf("Stored"))
        provider.findSongs(emptyList()).events().last().shouldBeInstanceOf<FlowEvent.Success<List<Song>>>()
            .result.map { it.genres } shouldBe listOf(listOf("Pop/Rock"), emptyList(), emptyList())
    }

    @Test
    fun `an album missing from a short listing keeps the stored genres`() {
        genreLibrary()
        val stored = sync().map { it.copy(genres = listOf("Stored")) }
        server.respond(ITEMS, "albums_page_1.json", query = mapOf("type" to "9", "X-Plex-Container-Start" to "0"))
        server.respond(ITEMS, "empty.json", query = mapOf("type" to "9", "X-Plex-Container-Start" to "500"))

        val songs = provider.findSongs(stored).events().last().shouldBeInstanceOf<FlowEvent.Success<List<Song>>>().result

        songs.map { it.genres } shouldBe listOf(listOf("Pop/Rock"), listOf("Jazz"), listOf("Stored"))
    }

    @Test
    fun `albums are not asked for when every track has a genre - nor for song paths`() {
        signedIn()
        server.respond(SECTIONS, "sections.json")
        server.respond(ITEMS, "songs_genres_all.json")

        sync()
        server.respond(ITEMS, "songs_genres.json")
        provider.findSongPaths().events()

        server.requestsTo(ITEMS).filter { it.url.parameters["type"] == "9" }.shouldBeEmpty()
    }

    @Test
    fun `an incremental sync gives changed and played tracks their album's genres from one album listing`() {
        signedIn()
        server.respond(SECTIONS, "sections.json")
        server.respond(ITEMS, "empty.json")
        val since = Instant.parse("2026-10-01T08:00:00Z")
        server.respond(ITEMS, "songs_genres.json", query = mapOf("updatedAt>>" to "${since.epochSeconds - 1}"))
        server.respond(ITEMS, "songs_genres_played.json", query = mapOf("lastViewedAt>>" to "${since.epochSeconds - 1}"))
        server.respond(ITEMS, "albums.json", query = mapOf("type" to "9"))

        val songs = provider.findSongsChangedSince(emptyList(), since).events().last().shouldBeInstanceOf<FlowEvent.Success<List<Song>>>().result

        songs.map { it.genres } shouldBe listOf(listOf("Pop/Rock"), listOf("Jazz"), emptyList(), listOf("Jazz"))
        server.requestsTo(ITEMS).count { it.url.parameters["type"] == "9" } shouldBe 1
    }

    @Test
    fun `a track whose full metadata is read for its bit depth has every genre from it`() {
        signedIn()
        server.respond(SECTIONS, "sections.json")
        server.respond(ITEMS, "songs_flac_mp3.json")
        server.respond("/library/metadata/21", "metadata_21_genres.json")

        sync().first().genres shouldBe listOf("Blues", "Soul", "Funk")
    }

    private fun genreLibrary() {
        signedIn()
        server.respond(SECTIONS, "sections.json")
        server.respond(ITEMS, "songs_genres.json")
        server.respond(ITEMS, "albums.json", query = mapOf("type" to "9"))
    }

    // Removals (#845)

    @Test
    fun `the song paths are listed from every music library - without reading the bit depths`() {
        signedIn()
        server.respond(SECTIONS, "sections_two_music.json")
        server.respond(ITEMS, "songs.json")
        server.respond("/library/sections/4/all", "songs_second_library.json")

        val event = provider.findSongPaths().events().last().shouldBeInstanceOf<FlowEvent.Success<List<String>>>()

        event.result.size shouldBe 4
        event.result.first() shouldBe "plex:///library/metadata/1"
        server.requestsTo("/library/metadata/101").shouldBeEmpty()
    }

    @Test
    fun `the songs are counted from the sections' totals with a single track asked for`() {
        signedIn()
        server.respond(SECTIONS, "sections_two_music.json")
        server.respond(ITEMS, "songs.json")
        server.respond("/library/sections/4/all", "songs_second_library.json")

        onVirtualTime { provider.countSongs() } shouldBe 4

        server.requestsTo(ITEMS).single().url.parameters["X-Plex-Container-Size"] shouldBe "1"
    }

    @Test
    fun `songs that can't be counted come back as unknown`() {
        signedIn()
        server.respond(SECTIONS, "sections.json")
        server.respond(ITEMS, code = 500)

        onVirtualTime { provider.countSongs() } shouldBe null
    }

    @Test
    fun `a failed section listing fails the song path listing`() {
        signedIn()
        server.respond(SECTIONS, code = 500)

        provider.findSongPaths().events().last().shouldBeInstanceOf<FlowEvent.Failure>()
    }

    private fun signedIn() {
        credentialStore.address = server.address
        credentialStore.authenticatedCredentials = AuthenticatedCredentials(accessToken = "token-1", userId = "user-1")
    }

    private fun sync(): List<Song> = provider.findSongs(emptyList()).events().last().shouldBeInstanceOf<FlowEvent.Success<List<Song>>>().result

    private fun syncPlaylists(library: List<Song>): List<PlaylistUpdateData> = syncListing(library).result.playlists

    private fun syncListing(library: List<Song>): FlowEvent.Success<PlaylistListing> = provider.findPlaylists(library).events().last()
        .shouldBeInstanceOf<FlowEvent.Success<PlaylistListing>>()

    private fun <T> Flow<T>.events(): List<T> = onVirtualTime { toList() }

    // Paging retries 5xx and 429 with a real-time backoff; virtual time skips it.
    private fun <T> onVirtualTime(block: suspend () -> T): T {
        var result: Any? = null
        runTest { result = block() }
        @Suppress("UNCHECKED_CAST")
        return result as T
    }

    private companion object {
        const val SECTIONS = "/library/sections"
        const val PLAYLISTS = "/playlists"
        const val ITEMS = "/library/sections/2/all"
    }
}
