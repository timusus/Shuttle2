package com.simplecityapps.localmediaprovider.local.provider.taglib

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.room.Room
import androidx.room.testing.MigrationTestHelper
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.simplecityapps.ktaglib.KTagLib
import com.simplecityapps.localmediaprovider.local.data.room.database.MediaDatabase
import com.simplecityapps.localmediaprovider.local.data.room.database.trackingIdentityChanges
import com.simplecityapps.localmediaprovider.local.data.room.migrations.ALL_MIGRATIONS
import com.simplecityapps.localmediaprovider.local.provider.testTagReadGuard
import com.simplecityapps.localmediaprovider.local.repository.LocalPlaylistRepository
import com.simplecityapps.localmediaprovider.local.repository.LocalSongRepository
import com.simplecityapps.localmediaprovider.local.repository.SafPlaylistFileSync
import com.simplecityapps.localmediaprovider.local.repository.libraryAlbumIndex
import com.simplecityapps.mediaprovider.MediaImporter
import com.simplecityapps.mediaprovider.ResourceMediaImportStrings
import com.simplecityapps.mediaprovider.model.AudioFile
import com.simplecityapps.saf.DocumentNode
import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import com.simplecityapps.shuttle.persistence.SourceStateStore
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric

private const val TEST_DB = "legacy-saf-songs-real-provider-test"
private const val AUTHORITY = "com.android.externalstorage.documents"

// The schema Play 1.0.10 (a3a79c54) shipped
private const val SCHEMA_1_0_10 = 40
private const val MODIFIED = 1_700_000_000_000
private const val ROAD_TRIP = 2L

/**
 * An S2-provider library saved by 1.0.10 (every song keyed by SAF document URI), upgraded through every migration and
 * imported by the real [TaglibMediaProvider], with MediaStore's listing and the documents provider faked at the edge.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
class LegacySafSongsRealProviderImportTest {
    @get:Rule
    val helper: MigrationTestHelper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), MediaDatabase::class.java)

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val testScheduler = TestCoroutineScheduler()
    private val dispatcher = UnconfinedTestDispatcher(testScheduler)
    private val sourceState = SourceStateStore(InMemoryKeyValueStore())
    private val tagReadGuard = testTagReadGuard(sourceState)
    private val tree = DocumentsContract.buildTreeDocumentUri(AUTHORITY, "primary:Music")
    private val mediaStore = FakeMediaStore()
    private lateinit var database: MediaDatabase

    @Suppress("DEPRECATION")
    private val primary = android.os.Environment.getExternalStorageDirectory().path

    private val legacyTree = DocumentsContract.buildTreeDocumentUri(AUTHORITY, "primary:")
    private var mounted: Set<String>? = null
    private var includeTrees = listOf(tree)
    private var extraTrees = emptyList<Uri>()
    private var removedTrees = emptyList<Uri>()
    private var filter = FolderFilter(includes = listOf("$primary/Music"))

    private val scanner =
        object : FileScanner(dispatcher) {
            override suspend fun getAudioFile(
                context: Context,
                kTagLib: KTagLib,
                node: DocumentNode,
                path: String
            ) = AudioFile(
                path = path,
                size = node.size,
                lastModified = node.lastModified,
                mimeType = node.mimeType,
                title = "Read ${node.displayName}",
                albumArtist = null,
                artists = emptyList(),
                album = null,
                track = null,
                trackTotal = null,
                disc = null,
                discTotal = null,
                duration = null,
                year = null,
                genres = emptyList(),
                replayGainTrack = null,
                replayGainAlbum = null,
                lyrics = null,
                grouping = null,
                bitRate = null,
                bitDepth = null,
                sampleRate = null,
                channelCount = null
            )
        }

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        Robolectric.setupContentProvider(TaglibHybridScanTest.Documents::class.java, AUTHORITY)
        Robolectric.setupContentProvider(TaglibMediaProviderTest.FakeMediaProvider::class.java, "media")
        TaglibMediaProviderTest.FakeMediaProvider.rows = emptyList()
        TaglibMediaProviderTest.FakeMediaProvider.playlistRows = emptyList()
        TaglibHybridScanTest.Documents.files.clear()
        TaglibHybridScanTest.Documents.lookupError = null
    }

    @After
    fun tearDown() {
        if (this::database.isInitialized) database.close()
        scope.cancel()
        Dispatchers.resetMain()
    }

    @Test
    fun `granted the songs MediaStore lists move to their file paths and a song under an include tree with no file goes with its playlist entry`() = runTest(dispatcher) {
        createLibrary("Album/Primary.mp3", "Other/Second.mp3", "Gone.mp3")
        mediaStore.listsFiles("Album/Primary.mp3", "Other/Second.mp3")
        documentsHold("Album/Primary.mp3", "Other/Second.mp3")

        import()

        songPaths() shouldBe mapOf(1L to "$primary/Music/Album/Primary.mp3", 2L to "$primary/Music/Other/Second.mp3")
        playlistEntries() shouldBe listOf(ROAD_TRIP to 1L, ROAD_TRIP to 2L)
    }

    @Test
    fun `without the media permission the legacy songs are kept, at their document URIs, with their playlist entries`() = runTest(dispatcher) {
        createLibrary("Album/Primary.mp3", "Other/Second.mp3", "Third.mp3")
        mediaStore.unreadable = true
        documentsHold("Album/Primary.mp3", "Other/Second.mp3", "Third.mp3")

        import()

        songPaths() shouldBe mapOf(1L to document("Album/Primary.mp3"), 2L to document("Other/Second.mp3"), 3L to document("Third.mp3"))
        playlistEntries() shouldBe listOf(ROAD_TRIP to 1L, ROAD_TRIP to 2L, ROAD_TRIP to 3L)
    }

    @Test
    fun `without the media permission or an include tree the import fails and keeps every song`() = runTest(dispatcher) {
        createLibrary("Album/Primary.mp3", "Other/Second.mp3")
        mediaStore.unreadable = true
        includeTrees = emptyList()

        import()

        songPaths() shouldBe mapOf(1L to document("Album/Primary.mp3"), 2L to document("Other/Second.mp3"))
        playlistEntries() shouldBe listOf(ROAD_TRIP to 1L, ROAD_TRIP to 2L)
    }

    @Test
    fun `a song kept while the permission was declined moves to its file once it is granted, and a third import changes nothing`() = runTest(dispatcher) {
        createLibrary("Album/Primary.mp3", "Other/Second.mp3")
        documentsHold("Album/Primary.mp3", "Other/Second.mp3")
        mediaStore.unreadable = true
        val importer = importer()

        importer.import()
        songPaths() shouldBe mapOf(1L to document("Album/Primary.mp3"), 2L to document("Other/Second.mp3"))

        mediaStore.unreadable = false
        mediaStore.listsFiles("Album/Primary.mp3", "Other/Second.mp3")
        importer.import()
        val afterGrant = mapOf(1L to "$primary/Music/Album/Primary.mp3", 2L to "$primary/Music/Other/Second.mp3")
        songPaths() shouldBe afterGrant
        playlistEntries() shouldBe listOf(ROAD_TRIP to 1L, ROAD_TRIP to 2L)

        importer.import()
        songPaths() shouldBe afterGrant
        playlistEntries() shouldBe listOf(ROAD_TRIP to 1L, ROAD_TRIP to 2L)
    }

    @Test
    fun `a legacy song in a folder the user excludes is removed by the exclusion import and the others move to their files`() = runTest(dispatcher) {
        createLibraryAt(legacy("Music/Album/Primary.mp3"), legacy("Music/Other/Second.mp3"))
        mediaStore.listsFiles("Album/Primary.mp3", "Other/Second.mp3")
        filter = FolderFilter(includes = listOf("$primary/Music"), excludes = listOf("$primary/Music/Album"))

        importer().import(foldersChanged = true)

        songPaths() shouldBe mapOf(2L to "$primary/Music/Other/Second.mp3")
        playlistEntries() shouldBe listOf(ROAD_TRIP to 2L)
    }

    @Test
    fun `a plain import after an exclusion holds a legacy song in a folder that is not excluded`() = runTest(dispatcher) {
        createLibraryAt(legacy("Music/Album/Primary.mp3"), legacy("Music/Gone.mp3"))
        mediaStore.listsFiles("Album/Primary.mp3")
        val importer = importer()
        filter = FolderFilter(includes = listOf("$primary/Music"), excludes = listOf("$primary/Music/Album"))

        importer.import(foldersChanged = true)
        importer.import()

        songPaths() shouldBe mapOf(2L to legacy("Music/Gone.mp3"))
        playlistEntries() shouldBe listOf(ROAD_TRIP to 2L)
    }

    @Test
    fun `adding a folder keeps an unmatched legacy song in another folder`() = runTest(dispatcher) {
        createLibraryAt(legacy("Music/Album/Primary.mp3"), legacy("Podcasts/Gone.mp3"))
        mediaStore.listsFiles("Album/Primary.mp3")
        val importer = importer()
        importer.import()

        val audiobooks = DocumentsContract.buildTreeDocumentUri(AUTHORITY, "primary:Audiobooks")
        includeTrees = listOf(tree, audiobooks)
        filter = FolderFilter(includes = listOf("$primary/Music", "$primary/Audiobooks"))
        importer.import(foldersChanged = true)

        songPaths() shouldBe mapOf(1L to "$primary/Music/Album/Primary.mp3", 2L to legacy("Podcasts/Gone.mp3"))
        playlistEntries() shouldBe listOf(ROAD_TRIP to 1L, ROAD_TRIP to 2L)
    }

    @Test
    fun `removing the folder an unmatched legacy song is in deletes it`() = runTest(dispatcher) {
        createLibraryAt(legacy("Music/Album/Primary.mp3"), legacy("Music/Gone.mp3"))
        mediaStore.listsFiles("Album/Primary.mp3")
        val importer = importer()
        importer.import()
        songPaths() shouldBe mapOf(1L to "$primary/Music/Album/Primary.mp3", 2L to legacy("Music/Gone.mp3"))

        includeTrees = emptyList()
        removedTrees = listOf(tree)
        filter = FolderFilter()
        importer.import(foldersChanged = true)

        songPaths() shouldBe mapOf(1L to "$primary/Music/Album/Primary.mp3")
        playlistEntries() shouldBe listOf(ROAD_TRIP to 1L)
    }

    @Test
    fun `removing an include tree keeps a legacy song under a nested tree that is still included`() = runTest(dispatcher) {
        createLibrary("Rock/Primary.mp3", "Rock/Gone.mp3", "Jazz/Gone.mp3")
        mediaStore.listsFiles("Rock/Primary.mp3")

        includeTrees = listOf(DocumentsContract.buildTreeDocumentUri(AUTHORITY, "primary:Music/Rock"))
        removedTrees = listOf(tree)
        filter = FolderFilter(includes = listOf("$primary/Music/Rock"))
        importer().import(foldersChanged = true)

        songPaths() shouldBe mapOf(1L to "$primary/Music/Rock/Primary.mp3", 2L to document("Rock/Gone.mp3"))
        playlistEntries() shouldBe listOf(ROAD_TRIP to 1L, ROAD_TRIP to 2L)
    }

    @Test
    fun `a legacy song whose grant was revoked is held while its folder is still listed`() = runTest(dispatcher) {
        createLibraryAt(legacy("Music/Album/Primary.mp3"), legacy("Music/Gone.mp3"))
        mediaStore.listsFiles("Album/Primary.mp3")
        includeTrees = emptyList()

        import()

        songPaths() shouldBe mapOf(1L to "$primary/Music/Album/Primary.mp3", 2L to legacy("Music/Gone.mp3"))
    }

    @Test
    fun `re-granting the tree a legacy song names makes it an ordinary song that goes with its file`() = runTest(dispatcher) {
        createLibraryAt(legacy("Music/Album/Primary.mp3"), legacy("Music/Gone.mp3"))
        mediaStore.listsFiles("Album/Primary.mp3")
        includeTrees = listOf(legacyTree)
        filter = FolderFilter(includes = listOf(primary))

        import()

        songPaths() shouldBe mapOf(1L to "$primary/Music/Album/Primary.mp3")
        playlistEntries() shouldBe listOf(ROAD_TRIP to 1L)
    }

    @Test
    fun `a legacy song is kept when its volume is not mounted`() = runTest(dispatcher) {
        createLibraryAt(legacy("Music/Album/Primary.mp3"), legacy("Music/Gone.mp3"))
        mediaStore.listsFiles("Album/Primary.mp3")
        mounted = emptySet()

        import()

        songPaths() shouldBe mapOf(1L to "$primary/Music/Album/Primary.mp3", 2L to legacy("Music/Gone.mp3"))
    }

    @Test
    fun `an extra tree document song whose file is gone is deleted`() = runTest(dispatcher) {
        val extra = DocumentsContract.buildTreeDocumentUri(AUTHORITY, "primary:Extra")
        val here = DocumentsContract.buildDocumentUriUsingTree(extra, "primary:Extra/Here.mp3").toString()
        createLibraryAt(here, DocumentsContract.buildDocumentUriUsingTree(extra, "primary:Extra/Gone.mp3").toString())
        TaglibHybridScanTest.Documents.files += "primary:Extra/Here.mp3"
        includeTrees = emptyList()
        extraTrees = listOf(extra)
        filter = FolderFilter()

        import()

        songPaths() shouldBe mapOf(1L to here)
        playlistEntries() shouldBe listOf(ROAD_TRIP to 1L)
    }

    @Test
    fun `legacy songs no file matches are kept with their playlist entries through every import`() = runTest(dispatcher) {
        createLibraryAt(legacy("Music/Album/Primary.mp3"), legacy("Music/Other/Second.mp3"), legacy("Music/Gone.mp3"), legacy("Music/Lost.mp3"))
        mediaStore.listsFiles("Album/Primary.mp3", "Other/Second.mp3")
        val importer = importer()
        val expected = mapOf(1L to "$primary/Music/Album/Primary.mp3", 2L to "$primary/Music/Other/Second.mp3", 3L to legacy("Music/Gone.mp3"), 4L to legacy("Music/Lost.mp3"))

        importer.import()
        songPaths() shouldBe expected
        playlistEntries().map { (_, songId) -> songId } shouldBe listOf(1L, 2L, 3L, 4L)

        importer.import()
        songPaths() shouldBe expected
        playlistEntries().map { (_, songId) -> songId } shouldBe listOf(1L, 2L, 3L, 4L)
    }

    @Test
    fun `the delete guard holds back a first import that would remove most of a large legacy library`() = runTest(dispatcher) {
        val names = (1..30).map { index -> "Track $index.mp3" }
        createLibrary(*names.toTypedArray())
        // Only one file is still there
        mediaStore.listsFiles(names.first())
        documentsHold(names.first())

        import()

        songPaths().size shouldBe 30
        playlistEntries().size shouldBe 30
    }

    private fun createLibrary(vararg names: String) = createLibraryAt(*names.map(::document).toTypedArray())

    private fun createLibraryAt(vararg paths: String) {
        helper.createDatabase(TEST_DB, SCHEMA_1_0_10).apply {
            paths.forEachIndexed { index, path -> insertSong(id = index + 1L, path = path) }
            execSQL("INSERT INTO playlists (id, name, sortOrder, mediaProvider, externalId) VALUES ($ROAD_TRIP, 'Road trip', 'Position', 'Shuttle', NULL)")
            paths.indices.forEach { index ->
                execSQL("INSERT INTO playlist_song_join (playlistId, songId, sortOrder) VALUES ($ROAD_TRIP, ${index + 1}, $index)")
            }
            close()
        }
        database =
            Room.databaseBuilder(context, MediaDatabase::class.java, TEST_DB).trackingIdentityChanges()
                .addMigrations(*ALL_MIGRATIONS)
                .allowMainThreadQueries()
                .build()
    }

    private fun FakeMediaStore.listsFiles(vararg names: String) = names.forEachIndexed { index, name ->
        put(
            MediaStoreAudioRow(
                MediaStoreAudioFile(id = 100L + index, path = "$primary/Music/$name", displayName = name.substringAfterLast('/'), size = 10, lastModified = MODIFIED, mimeType = "audio/mpeg", duration = 180_000),
                generation = 1
            )
        )
    }

    private fun documentsHold(vararg names: String) {
        TaglibHybridScanTest.Documents.files += names.map { name -> "primary:Music/$name" }
    }

    private fun document(name: String) = DocumentsContract.buildDocumentUriUsingTree(tree, "primary:Music/$name").toString()

    // A song 1.0.10 stored under a tree the user no longer has
    private fun legacy(relativePath: String) = DocumentsContract.buildDocumentUriUsingTree(legacyTree, "primary:$relativePath").toString()

    private fun importer(): MediaImporter {
        val provider =
            TaglibMediaProvider(
                context,
                kTagLibWithoutNativeLibrary(),
                scanner,
                tagReadGuard,
                dispatcher,
                grantedTrees = { includeTrees },
                mountedRoots = { mounted ?: setOf("$primary/") },
                mediaStoreFiles = MediaStoreAudioLister(mediaStore, store = null)
            ) { ScannerFolders(filter = filter, includeTrees = includeTrees, extraTrees = extraTrees, removedTrees = removedTrees) }
        return MediaImporter(
            strings = ResourceMediaImportStrings(context),
            songRepository = LocalSongRepository(scope, dispatcher, database.songDataDao(), database.libraryAlbumIndex()),
            playlistStore = LocalPlaylistRepository(scope, dispatcher, database.playlistDataDao(), database.playlistSongJoinDataDao(), SafPlaylistFileSync(context, database.songDataDao(), Dispatchers.Unconfined), database.libraryAlbumIndex()),
            sourceState = sourceState,
            afterImport = {}
        ).also { importer -> importer.mediaProviders += provider }
    }

    private suspend fun import() = importer().import()

    private suspend fun songPaths(): Map<Long, String> = database.songDataDao().get().sortedBy { song -> song.id }.associate { song -> song.id to song.path }

    private fun playlistEntries(): List<Pair<Long, Long>> = database.openHelper.readableDatabase.query("SELECT playlistId, songId FROM playlist_song_join ORDER BY sortOrder").use { cursor ->
        buildList { while (cursor.moveToNext()) add(cursor.getLong(0) to cursor.getLong(1)) }
    }

    // KTagLib's constructor loads the native library, which a JVM test can't; the fake scanner never reads through it
    private fun kTagLibWithoutNativeLibrary(): KTagLib {
        val unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null) as sun.misc.Unsafe
        return unsafe.allocateInstance(KTagLib::class.java) as KTagLib
    }
}

private fun SupportSQLiteDatabase.insertSong(
    id: Long,
    path: String
) {
    execSQL(
        "INSERT INTO songs (id, name, track, disc, duration, year, genres, path, albumArtist, artists, album, size, mimeType, lastModified, " +
            "playbackPosition, playCount, lastPlayed, lastCompleted, blacklisted, externalId, mediaProvider) " +
            "VALUES (?, ?, 1, 1, 180000, NULL, '', ?, 'Artist', 'Artist', 'Album', 10, 'audio/mpeg', $MODIFIED, 0, 0, NULL, NULL, 0, NULL, 'Shuttle')",
        arrayOf<Any?>(id, "Song $id", path)
    )
}
