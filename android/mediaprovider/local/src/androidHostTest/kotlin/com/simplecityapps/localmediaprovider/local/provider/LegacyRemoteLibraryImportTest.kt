package com.simplecityapps.localmediaprovider.local.provider

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.simplecityapps.localmediaprovider.local.data.room.database.MediaDatabase
import com.simplecityapps.localmediaprovider.local.data.room.database.trackingIdentityChanges
import com.simplecityapps.localmediaprovider.local.data.room.migrations.ALL_MIGRATIONS
import com.simplecityapps.localmediaprovider.local.repository.LocalPlaylistRepository
import com.simplecityapps.localmediaprovider.local.repository.LocalSongRepository
import com.simplecityapps.localmediaprovider.local.repository.SafPlaylistFileSync
import com.simplecityapps.localmediaprovider.local.repository.libraryAlbumIndex
import com.simplecityapps.mediaprovider.ClientIdentity
import com.simplecityapps.mediaprovider.MediaImporter
import com.simplecityapps.mediaprovider.MediaProvider
import com.simplecityapps.mediaprovider.ResourceMediaImportStrings
import com.simplecityapps.mediaprovider.server.AuthenticatedCredentials
import com.simplecityapps.mediaprovider.server.FixtureServer
import com.simplecityapps.mediaprovider.server.ServerCredentialStore
import com.simplecityapps.mediaprovider.server.ServerStrings
import com.simplecityapps.mediaprovider.server.StreamProfile
import com.simplecityapps.mediaprovider.server.mediabrowser.MediaBrowserServer
import com.simplecityapps.networking.createHttpClient
import com.simplecityapps.playback.persistence.PlaybackPreferenceManager
import com.simplecityapps.playback.persistence.readSavedQueue
import com.simplecityapps.playback.queue.ShuffleMode
import com.simplecityapps.provider.emby.EmbyAuthenticationManager
import com.simplecityapps.provider.emby.EmbyMediaProvider
import com.simplecityapps.provider.jellyfin.JellyfinAuthenticationManager
import com.simplecityapps.provider.jellyfin.JellyfinMediaProvider
import com.simplecityapps.provider.plex.PlexAuthenticationManager
import com.simplecityapps.provider.plex.PlexMediaProvider
import com.simplecityapps.provider.plex.PlexStrings
import com.simplecityapps.provider.plex.http.UserService
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import com.simplecityapps.shuttle.persistence.SecurePreferenceManager
import com.simplecityapps.shuttle.persistence.SourceStateStore
import com.simplecityapps.shuttle.query.SongQuery
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.shouldBe
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

private const val TEST_DB = "legacy-remote-library"
private const val SCHEMA_1_0_10 = 40
private const val MODIFIED = 1_700_000_000_000
private const val ROAD_TRIP = 7L

/**
 * The first sync of a Jellyfin, Emby or Plex library over the songs 1.0.10 saved (schema 40), through the real providers
 * and importer against a fake server listing the same songs: each keeps its id, play count and playlist entry.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class LegacyRemoteLibraryImportTest {
    @get:Rule
    val helper: MigrationTestHelper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), MediaDatabase::class.java)

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dispatcher = UnconfinedTestDispatcher(TestCoroutineScheduler())
    private lateinit var database: MediaDatabase

    @After
    fun tearDown() {
        if (::database.isInitialized) database.close()
        scope.cancel()
    }

    @Test
    fun `a Jellyfin library saved by 1_0_10 keeps its songs, play counts and playlist entries`() = runTest(dispatcher) {
        val server = jellyfinServer()
        createLibrary("Jellyfin", paths = listOf("jellyfin://item/song-1", "jellyfin://item/song-2", "jellyfin://item/song-3"), externalIds = listOf("song-1", "song-2", "song-3"))

        import(jellyfinProvider(server))

        assertKept()
    }

    @Test
    fun `an Emby library saved by 1_0_10 keeps its songs, play counts and playlist entries`() = runTest(dispatcher) {
        val server = embyServer()
        createLibrary("Emby", paths = listOf("emby://item/101", "emby://item/102", "emby://item/103"), externalIds = listOf("101", "102", "103"))

        import(embyProvider(server))

        assertKept()
    }

    @Test
    fun `a Plex library saved by 1_0_10 keeps its songs, play counts and playlist entries`() = runTest(dispatcher) {
        val server = plexServer()
        createLibrary(
            "Plex",
            paths = listOf("plex:///library/metadata/1", "plex:///library/metadata/2", "plex:///library/metadata/3"),
            externalIds = listOf("/library/parts/1/file.mp3", "/library/parts/2/file.mp3", "/library/parts/3/file.m4a")
        )

        import(plexProvider(server))

        assertKept()
    }

    @Test
    fun `songs 1_0_10 had in its Favorites playlist are still favourites after the import`() = forEachRemote { remote ->
        remote.createLibrary {
            execSQL("INSERT INTO playlists (id, name, sortOrder, mediaProvider, externalId) VALUES (8, 'Favorites', 'Position', 'Shuttle', NULL)")
            execSQL("INSERT INTO playlist_song_join (playlistId, songId, sortOrder) VALUES (8, 2, 0)")
            execSQL("INSERT INTO playlist_song_join (playlistId, songId, sortOrder) VALUES (8, 3, 1)")
        }

        import(remote.provider(remote.server(3)))

        database.songDataDao().get().filter { it.favouritedAt != null }.map { it.id }.sorted() shouldBe listOf(2L, 3L)
        playlistEntries() shouldBe listOf(ROAD_TRIP to 1L, ROAD_TRIP to 3L)
    }

    @Test
    fun `a 1_0_10 library cannot hold two rows for one server item`() {
        // A remote song's path is built from its server id and the path is unique, so there is no duplicate to merge
        val legacy = helper.createDatabase(TEST_DB, SCHEMA_1_0_10)
        legacy.insertSong(1, "jellyfin://item/song-1", "song-1", "Jellyfin", playCount = 5)
        shouldThrow<SQLiteConstraintException> { legacy.insertSong(2, "jellyfin://item/song-1", "song-1", "Jellyfin", playCount = 2) }
        legacy.close()
    }

    @Test
    fun `a legacy song the server no longer lists is deleted with its playlist entry`() = forEachRemote { remote ->
        remote.createLibrary()

        import(remote.provider(remote.server(2)))

        database.songDataDao().get().sortedBy { it.id }.map { it.id } shouldBe listOf(1L, 2L)
        playlistEntries() shouldBe listOf(ROAD_TRIP to 1L)
    }

    @Test
    fun `a server that lists nothing deletes no legacy song on its first import`() = forEachRemote { remote ->
        remote.createLibrary()

        import(remote.provider(remote.server(0)))

        database.songDataDao().get().sortedBy { it.id }.map { it.id } shouldBe listOf(1L, 2L, 3L)
        playlistEntries() shouldBe listOf(ROAD_TRIP to 1L, ROAD_TRIP to 3L)
    }

    @Test
    fun `the queue 1_0_10 saved restores to the same songs after the import`() = forEachRemote { remote ->
        remote.createLibrary()
        val saved = PlaybackPreferenceManager(InMemoryKeyValueStore()).apply {
            queueIds = "1,2,3"
            shuffleQueueIds = "3,1,2"
        }

        import(remote.provider(remote.server(3)))

        val lookUp: suspend (List<Long>) -> Map<Long, Song> = { ids -> songRepository().loadSongs(SongQuery.SongIds(ids)).associateBy { it.id } }
        val restored = saved.readSavedQueue(ShuffleMode.On, 0, songsById = lookUp)
        restored?.songs?.map { it.id } shouldBe listOf(1L, 2L, 3L)
        restored?.shuffleSongs?.map { it.id } shouldBe listOf(3L, 1L, 2L)
    }

    /** One of Jellyfin, Emby or Plex: the paths and server ids 1.0.10 saved for its three songs, and a fake server listing the first [listed] of them. */
    private inner class Remote(
        val name: String,
        val paths: List<String>,
        val externalIds: List<String>,
        val server: (listed: Int) -> FixtureServer,
        val provider: (FixtureServer) -> MediaProvider
    ) {
        fun createLibrary(extra: SupportSQLiteDatabase.() -> Unit = {}) = createLibrary(name, paths, externalIds, extra)
    }

    private fun forEachRemote(test: suspend (Remote) -> Unit) = runTest(dispatcher) {
        listOf(
            Remote("Jellyfin", listOf("jellyfin://item/song-1", "jellyfin://item/song-2", "jellyfin://item/song-3"), listOf("song-1", "song-2", "song-3"), { jellyfinServer(it) }, { jellyfinProvider(it) }),
            Remote("Emby", listOf("emby://item/101", "emby://item/102", "emby://item/103"), listOf("101", "102", "103"), { embyServer(it) }, { embyProvider(it) }),
            Remote(
                "Plex",
                listOf("plex:///library/metadata/1", "plex:///library/metadata/2", "plex:///library/metadata/3"),
                listOf("/library/parts/1/file.mp3", "/library/parts/2/file.mp3", "/library/parts/3/file.m4a"),
                { plexServer(it) },
                { plexProvider(it) }
            )
        ).forEach { remote ->
            test(remote)
            // Each remote gets a fresh database
            database.close()
            context.deleteDatabase(TEST_DB)
        }
    }

    private fun SupportSQLiteDatabase.insertSong(
        id: Long,
        path: String,
        externalId: String,
        providerName: String,
        playCount: Int
    ) {
        execSQL(
            "INSERT INTO songs (id, name, track, disc, duration, year, genres, path, albumArtist, artists, album, size, mimeType, lastModified, " +
                "playbackPosition, playCount, lastPlayed, lastCompleted, blacklisted, externalId, mediaProvider) " +
                "VALUES (?, ?, 1, 1, 180000, NULL, '', ?, 'Artist', 'Artist', 'Album', 10, 'audio/mpeg', $MODIFIED, 0, ?, NULL, NULL, 0, ?, ?)",
            arrayOf<Any?>(id, "Song $id", path, playCount, externalId, providerName)
        )
    }

    private suspend fun assertKept() {
        val songs = database.songDataDao().get().sortedBy { it.id }
        songs.map { it.id } shouldBe listOf(1L, 2L, 3L)
        songs.map { it.playCount } shouldBe listOf(5, 0, 0)
        playlistEntries() shouldBe listOf(ROAD_TRIP to 1L, ROAD_TRIP to 3L)
    }

    private fun createLibrary(
        providerName: String,
        paths: List<String>,
        externalIds: List<String>,
        extra: SupportSQLiteDatabase.() -> Unit = {}
    ) {
        helper.createDatabase(TEST_DB, SCHEMA_1_0_10).apply {
            paths.forEachIndexed { index, path -> insertSong(index + 1L, path, externalIds[index], providerName, if (index == 0) 5 else 0) }
            execSQL("INSERT INTO playlists (id, name, sortOrder, mediaProvider, externalId) VALUES ($ROAD_TRIP, 'Road trip', 'Position', 'Shuttle', NULL)")
            execSQL("INSERT INTO playlist_song_join (playlistId, songId, sortOrder) VALUES ($ROAD_TRIP, 1, 0)")
            execSQL("INSERT INTO playlist_song_join (playlistId, songId, sortOrder) VALUES ($ROAD_TRIP, 3, 1)")
            extra()
            close()
        }
        database =
            Room.databaseBuilder(context, MediaDatabase::class.java, TEST_DB).trackingIdentityChanges()
                .addMigrations(*ALL_MIGRATIONS)
                .allowMainThreadQueries()
                .build()
    }

    private fun songRepository() = LocalSongRepository(scope, dispatcher, database.songDataDao(), database.libraryAlbumIndex())

    private suspend fun import(provider: MediaProvider) {
        MediaImporter(
            strings = ResourceMediaImportStrings(context),
            songRepository = songRepository(),
            playlistStore = LocalPlaylistRepository(scope, dispatcher, database.playlistDataDao(), database.playlistSongJoinDataDao(), SafPlaylistFileSync(context, database.songDataDao(), Dispatchers.Unconfined), database.libraryAlbumIndex()),
            sourceState = SourceStateStore(InMemoryKeyValueStore()),
            afterImport = {}
        ).also { importer -> importer.mediaProviders += provider }.import()
    }

    private fun playlistEntries(): List<Pair<Long, Long>> = database.openHelper.readableDatabase.query("SELECT playlistId, songId FROM playlist_song_join ORDER BY sortOrder").use { cursor ->
        buildList { while (cursor.moveToNext()) add(cursor.getLong(0) to cursor.getLong(1)) }
    }

    // Servers

    private val identity = ClientIdentity(id = "device-1", clientName = "Shuttle2.0", version = "2026.09.26", deviceName = "Pixel")
    private val clock = object : Clock {
        override fun now() = Instant.parse("2026-10-04T09:00:00Z")
    }
    private val strings = object : ServerStrings {
        override val addressMissing = "No server address"
        override val authenticationError = "Signing in failed"
        override val musicLibraryMissing = "No music library"
        override val unknownName = "Unknown"
    }

    private fun credentials(prefix: String, address: String) = ServerCredentialStore(SecurePreferenceManager(InMemoryKeyValueStore()), prefix).apply {
        this.address = address
        authenticatedCredentials = AuthenticatedCredentials(accessToken = "token-1", userId = "user-1")
    }

    private fun mediaBrowserServer(ids: List<String>, mePath: String) = FixtureServer { name -> FIXTURES.getValue(name) }.apply {
        respond(mePath, "me")
        respond("/Users/user-1/Views", "views")
        respond("/Users/user-1/Items", "items:${ids.joinToString(",")}")
    }

    private fun jellyfinServer(listed: Int = 3) = mediaBrowserServer(listOf("song-1", "song-2", "song-3").take(listed), "/Users/Me")

    private fun embyServer(listed: Int = 3) = mediaBrowserServer(listOf("101", "102", "103").take(listed), "/emby/Users/user-1")

    private fun jellyfinProvider(server: FixtureServer): MediaProvider {
        val client = createHttpClient(server.engine)
        val store = credentials("jellyfin", server.address)
        return JellyfinMediaProvider(
            strings,
            JellyfinAuthenticationManager(client, store, identity, StreamProfile.Android),
            com.simplecityapps.mediaprovider.server.mediabrowser.ItemsService(client, MediaBrowserServer.Jellyfin, identity),
            clock,
            SourceStateStore(InMemoryKeyValueStore())
        )
    }

    private fun embyProvider(server: FixtureServer): MediaProvider {
        val client = createHttpClient(server.engine)
        val store = credentials("emby", server.address)
        return EmbyMediaProvider(
            strings,
            EmbyAuthenticationManager(client, store, identity, StreamProfile.Android),
            com.simplecityapps.mediaprovider.server.mediabrowser.ItemsService(client, MediaBrowserServer.Emby, identity),
            clock,
            SourceStateStore(InMemoryKeyValueStore())
        )
    }

    private fun plexServer(listed: Int = 3) = FixtureServer { name -> FIXTURES.getValue(name) }.apply {
        respond("/library/sections", "plex-sections")
        respond("/library/sections/2/all", "plex-items:$listed")
    }

    private fun plexProvider(server: FixtureServer): MediaProvider {
        val client = createHttpClient(server.engine)
        val store = credentials("plex", server.address)
        return PlexMediaProvider(
            strings,
            object : PlexStrings {
                override val musicLibraryMissing = "No music library"
            },
            PlexAuthenticationManager(UserService(client), store, identity),
            com.simplecityapps.provider.plex.http.ItemsService(client),
            clock,
            SourceStateStore(InMemoryKeyValueStore())
        )
    }

    private companion object {
        fun item(id: String, index: Int) = """{"Name":"Song $index","Id":"$id","RunTimeTicks":1800000000,"IndexNumber":$index,"ParentIndexNumber":1,"Genres":[],"Artists":["Artist"],"ArtistItems":[{"Name":"Artist","Id":"artist-1"}],"Album":"Album","AlbumId":"album-1","AlbumArtist":"Artist"}"""

        fun plexItem(index: Int, extension: String) = """{"key":"/library/metadata/$index","type":"track","guid":"plex://track/$index","index":$index,"parentIndex":1,"title":"Song $index","duration":180000,"parentTitle":"Album","grandparentTitle":"Artist","Media":[{"id":$index,"duration":180000,"bitrate":320,"audioChannels":2,"audioCodec":"mp3","container":"$extension","Part":[{"id":$index,"key":"/library/parts/$index/file.$extension","duration":180000,"file":"/music/$index.$extension","size":4200000,"container":"$extension"}]}],"addedAt":1709299200}"""

        // Fixture names the servers are asked for, answered as the real servers' JSON
        val FIXTURES: Map<String, String> =
            object : HashMap<String, String>() {
                override fun get(key: String): String? = super.get(key) ?: key.removePrefix("plex-items:").takeIf { key.startsWith("plex-items:") }?.let { listed ->
                    val items = (1..listed.toInt()).map { index -> plexItem(index, if (index == 3) "m4a" else "mp3") }
                    """{"MediaContainer":{"Metadata":[${items.joinToString(",")}],"totalSize":${items.size}}}"""
                } ?: key.removePrefix("items:").takeIf { key.startsWith("items:") }?.let { ids ->
                    val items = ids.split(',').filter { it.isNotEmpty() }.mapIndexed { index, id -> item(id, index + 1) }
                    """{"Items":[${items.joinToString(",")}],"TotalRecordCount":${items.size},"StartIndex":0}"""
                }
            }.apply {
                put("me", """{"Name":"shuttle-test","Id":"user-1","Policy":{"EnableContentDownloading":true}}""")
                put("views", """{"Items":[{"Name":"Music","Id":"lib-music","CollectionType":"music"}],"TotalRecordCount":1,"StartIndex":0}""")
                put("plex-sections", """{"MediaContainer":{"Directory":[{"key":"2","title":"Music","type":"artist"}]}}""")
            }
    }
}
