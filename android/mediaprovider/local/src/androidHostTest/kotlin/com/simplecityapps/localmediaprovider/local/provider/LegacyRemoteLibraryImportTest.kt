package com.simplecityapps.localmediaprovider.local.provider

import android.content.Context
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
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
import com.simplecityapps.provider.emby.EmbyAuthenticationManager
import com.simplecityapps.provider.emby.EmbyMediaProvider
import com.simplecityapps.provider.jellyfin.JellyfinAuthenticationManager
import com.simplecityapps.provider.jellyfin.JellyfinMediaProvider
import com.simplecityapps.provider.plex.PlexAuthenticationManager
import com.simplecityapps.provider.plex.PlexMediaProvider
import com.simplecityapps.provider.plex.PlexStrings
import com.simplecityapps.provider.plex.http.UserService
import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import com.simplecityapps.shuttle.persistence.SecurePreferenceManager
import com.simplecityapps.shuttle.persistence.SourceStateStore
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
        database.close()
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

    private suspend fun assertKept() {
        val songs = database.songDataDao().get().sortedBy { it.id }
        songs.map { it.id } shouldBe listOf(1L, 2L, 3L)
        songs.map { it.playCount } shouldBe listOf(5, 0, 0)
        playlistEntries() shouldBe listOf(ROAD_TRIP to 1L, ROAD_TRIP to 3L)
    }

    private fun createLibrary(
        providerName: String,
        paths: List<String>,
        externalIds: List<String>
    ) {
        helper.createDatabase(TEST_DB, SCHEMA_1_0_10).apply {
            paths.forEachIndexed { index, path ->
                execSQL(
                    "INSERT INTO songs (id, name, track, disc, duration, year, genres, path, albumArtist, artists, album, size, mimeType, lastModified, " +
                        "playbackPosition, playCount, lastPlayed, lastCompleted, blacklisted, externalId, mediaProvider) " +
                        "VALUES (?, ?, 1, 1, 180000, NULL, '', ?, 'Artist', 'Artist', 'Album', 10, 'audio/mpeg', $MODIFIED, 0, ?, NULL, NULL, 0, ?, ?)",
                    arrayOf<Any?>(index + 1L, "Song ${index + 1}", path, if (index == 0) 5 else 0, externalIds[index], providerName)
                )
            }
            execSQL("INSERT INTO playlists (id, name, sortOrder, mediaProvider, externalId) VALUES ($ROAD_TRIP, 'Road trip', 'Position', 'Shuttle', NULL)")
            execSQL("INSERT INTO playlist_song_join (playlistId, songId, sortOrder) VALUES ($ROAD_TRIP, 1, 0)")
            execSQL("INSERT INTO playlist_song_join (playlistId, songId, sortOrder) VALUES ($ROAD_TRIP, 3, 1)")
            close()
        }
        database =
            Room.databaseBuilder(context, MediaDatabase::class.java, TEST_DB).trackingIdentityChanges()
                .addMigrations(*ALL_MIGRATIONS)
                .allowMainThreadQueries()
                .build()
    }

    private suspend fun import(provider: MediaProvider) {
        MediaImporter(
            strings = ResourceMediaImportStrings(context),
            songRepository = LocalSongRepository(scope, dispatcher, database.songDataDao(), database.libraryAlbumIndex()),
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

    private fun jellyfinServer() = mediaBrowserServer(listOf("song-1", "song-2", "song-3"), "/Users/Me")

    private fun embyServer() = mediaBrowserServer(listOf("101", "102", "103"), "/emby/Users/Me")

    private fun jellyfinProvider(server: FixtureServer): MediaProvider {
        val client = createHttpClient(server.engine)
        val store = credentials("jellyfin", server.address)
        return JellyfinMediaProvider(
            strings,
            JellyfinAuthenticationManager(client, store, identity, StreamProfile.Android),
            com.simplecityapps.mediaprovider.server.mediabrowser.ItemsService(client, MediaBrowserServer.Jellyfin, identity),
            clock
        )
    }

    private fun embyProvider(server: FixtureServer): MediaProvider {
        val client = createHttpClient(server.engine)
        val store = credentials("emby", server.address)
        return EmbyMediaProvider(
            strings,
            EmbyAuthenticationManager(client, store, identity, StreamProfile.Android),
            com.simplecityapps.mediaprovider.server.mediabrowser.ItemsService(client, MediaBrowserServer.Emby, identity),
            clock
        )
    }

    private fun plexServer() = FixtureServer { name -> FIXTURES.getValue(name) }.apply {
        respond("/library/sections", "plex-sections")
        respond("/library/sections/2/all", "plex-items")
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
            clock
        )
    }

    private companion object {
        fun item(id: String, index: Int) = """{"Name":"Song $index","Id":"$id","RunTimeTicks":1800000000,"IndexNumber":$index,"ParentIndexNumber":1,"Genres":[],"Artists":["Artist"],"ArtistItems":[{"Name":"Artist","Id":"artist-1"}],"Album":"Album","AlbumId":"album-1","AlbumArtist":"Artist"}"""

        fun plexItem(index: Int, extension: String) = """{"key":"/library/metadata/$index","type":"track","guid":"plex://track/$index","index":$index,"parentIndex":1,"title":"Song $index","duration":180000,"parentTitle":"Album","grandparentTitle":"Artist","Media":[{"id":$index,"duration":180000,"bitrate":320,"audioChannels":2,"audioCodec":"mp3","container":"$extension","Part":[{"id":$index,"key":"/library/parts/$index/file.$extension","duration":180000,"file":"/music/$index.$extension","size":4200000,"container":"$extension"}]}],"addedAt":1709299200}"""

        // Fixture names the servers are asked for, answered as the real servers' JSON
        val FIXTURES: Map<String, String> =
            object : HashMap<String, String>() {
                override fun get(key: String): String? = super.get(key) ?: key.removePrefix("items:").takeIf { key.startsWith("items:") }?.let { ids ->
                    val items = ids.split(',').mapIndexed { index, id -> item(id, index + 1) }
                    """{"Items":[${items.joinToString(",")}],"TotalRecordCount":${items.size},"StartIndex":0}"""
                }
            }.apply {
                put("me", """{"Name":"shuttle-test","Id":"user-1","Policy":{"EnableContentDownloading":true}}""")
                put("views", """{"Items":[{"Name":"Music","Id":"lib-music","CollectionType":"music"}],"TotalRecordCount":1,"StartIndex":0}""")
                put("plex-sections", """{"MediaContainer":{"Directory":[{"key":"2","title":"Music","type":"artist"}]}}""")
                put("plex-items", """{"MediaContainer":{"Metadata":[${plexItem(1, "mp3")},${plexItem(2, "mp3")},${plexItem(3, "m4a")}],"totalSize":3}}""")
            }
    }
}
