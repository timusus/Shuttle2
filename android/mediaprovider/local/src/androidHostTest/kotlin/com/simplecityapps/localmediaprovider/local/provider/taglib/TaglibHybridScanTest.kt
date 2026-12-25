package com.simplecityapps.localmediaprovider.local.provider.taglib

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.simplecityapps.ktaglib.KTagLib
import com.simplecityapps.localmediaprovider.local.provider.testTagReadGuard
import com.simplecityapps.mediaprovider.FlowEvent
import com.simplecityapps.mediaprovider.MediaImporter
import com.simplecityapps.mediaprovider.PlaylistListing
import com.simplecityapps.mediaprovider.SongPathRemap
import com.simplecityapps.mediaprovider.model.AudioFile
import com.simplecityapps.saf.DocumentNode
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import com.simplecityapps.shuttle.persistence.SourceStateStore
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import java.io.File
import java.util.Collections
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric

private const val AUTHORITY = "com.android.externalstorage.documents"
private const val CLOUD_AUTHORITY = "com.example.cloud.documents"

// Whole seconds plus a part MediaStore doesn't keep, so a walk's date for an unchanged file only matches a stored one cut to seconds
private const val MODIFIED = 1_700_000_000_123

/**
 * The include tree primary:Music holds a.mp3 (which MediaStore lists, unless a test empties its listing) and, in a
 * `.nomedia` folder MediaStore skips, Hidden/b.mp3 and Hidden/x.m3u.
 */
@RunWith(AndroidJUnit4::class)
class TaglibHybridScanTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val preferences = SourceStateStore(InMemoryKeyValueStore())
    private val tagReadGuard = testTagReadGuard(preferences)
    private val tree = DocumentsContract.buildTreeDocumentUri(AUTHORITY, "primary:Music")
    private val cloudTree = DocumentsContract.buildTreeDocumentUri(CLOUD_AUTHORITY, "music")

    @Suppress("DEPRECATION")
    private val primary = android.os.Environment.getExternalStorageDirectory().path

    // Read from the scan's concurrent workers
    private val read: MutableList<String> = Collections.synchronizedList(mutableListOf())

    private val testScheduler = TestCoroutineScheduler()
    private val dispatcher = UnconfinedTestDispatcher(testScheduler)

    private val scanner =
        object : FileScanner(dispatcher) {
            override suspend fun getAudioFile(
                context: Context,
                kTagLib: KTagLib,
                node: DocumentNode,
                path: String
            ): AudioFile {
                read += node.displayName
                return audioFile(path, node)
            }
        }

    @Before
    fun setUp() {
        Robolectric.setupContentProvider(Documents::class.java, AUTHORITY)
        Robolectric.setupContentProvider(TaglibMediaProviderTest.FakeMediaProvider::class.java, "media")
        TaglibMediaProviderTest.FakeMediaProvider.rows = listOf(arrayOf(1L, "$primary/Music/a.mp3", "a.mp3", 10L, MODIFIED / 1000, "audio/mpeg", 1000L))
        TaglibMediaProviderTest.FakeMediaProvider.playlistRows = emptyList()
        TaglibMediaProviderTest.FakeMediaProvider.audioQueries.set(0)
        Documents.files.clear()
        Documents.files += listOf("primary:Music/a.mp3", "primary:Music/Hidden/b.mp3", "primary:Music/Hidden/x.m3u")
        Documents.listed.clear()
        Documents.lookedUp.clear()
        Documents.lookupError = null
        Documents.noCursor = false
        Documents.emptyCursor = false
        Documents.unlistable = null
        Documents.unlistableTree = null
    }

    @Test
    fun `a routine import trusts MediaStore and doesn't walk the folder`() = runTest(dispatcher) {
        val songs = provider().findSongs(listOf(stored("a.mp3"))).songs()

        songs.map { it.path } shouldBe listOf("$primary/Music/a.mp3")
        Documents.listed.toList() shouldBe emptyList()
    }

    @Test
    fun `a folder MediaStore lists nothing in is walked on a routine import`() = runTest(dispatcher) {
        TaglibMediaProviderTest.FakeMediaProvider.rows = emptyList()

        val songs = provider().findSongs(emptyList()).songs()

        songs.map { it.path } shouldContainExactlyInAnyOrder listOf(document("a.mp3"), document("Hidden/b.mp3"))
    }

    @Test
    fun `a song only a walk found is stored under its document URI, which is how it's played and read`() = runTest(dispatcher) {
        val songs = provider().findSongsThoroughly(listOf(stored("a.mp3"))).songs()

        val walked = songs.single { it.name == "Read b.mp3" }
        // Not a file path, which playback and artwork would open directly and a .nomedia folder's file denies
        walked.path shouldBe document("Hidden/b.mp3")
        walked.path.startsWith("content://") shouldBe true
    }

    @Test
    fun `a thorough import walks the folder and finds a file MediaStore and the walk both list once`() = runTest(dispatcher) {
        val songs = provider().findSongsThoroughly(listOf(stored("a.mp3"))).songs()

        songs.map { it.path } shouldContainExactlyInAnyOrder listOf("$primary/Music/a.mp3", document("Hidden/b.mp3"))
        // a.mp3 is MediaStore's, unchanged, so only the file the walk added is read
        read.toList() shouldBe listOf("b.mp3")
        Documents.listed.toList() shouldContainExactlyInAnyOrder listOf("primary:Music", "primary:Music/Hidden")
    }

    @Test
    fun `an unchanged song only a walk found is reused, compared at the whole seconds MediaStore keeps`() = runTest(dispatcher) {
        val songs = provider().findSongsThoroughly(listOf(stored("a.mp3"), storedDocument("Hidden/b.mp3"))).songs()

        songs.map { it.name } shouldContainExactlyInAnyOrder listOf("Stored a.mp3", "Stored Hidden/b.mp3")
        songs.map { it.path } shouldContainExactlyInAnyOrder listOf("$primary/Music/a.mp3", document("Hidden/b.mp3"))
        read.toList() shouldBe emptyList()
    }

    @Test
    fun `an unchanged song only a walk found is reused when a routine import looks it up`() = runTest(dispatcher) {
        val songs = provider().findSongs(listOf(stored("a.mp3"), storedDocument("Hidden/b.mp3"))).songs()

        songs.map { it.name } shouldContainExactlyInAnyOrder listOf("Stored a.mp3", "Stored Hidden/b.mp3")
        read.toList() shouldBe emptyList()
    }

    @Test
    fun `a song only a walk found stays through routine imports until its file is gone`() = runTest(dispatcher) {
        val existing = listOf(stored("a.mp3"), storedDocument("Hidden/b.mp3"))

        provider().findSongs(existing).songs().map { it.path } shouldContainExactlyInAnyOrder existing.map { it.path }
        // Looked up on its own, not by walking the folder
        Documents.listed.toList() shouldBe emptyList()
        Documents.lookedUp.toList() shouldBe listOf("primary:Music/Hidden/b.mp3")

        Documents.files -= "primary:Music/Hidden/b.mp3"

        provider().findSongs(existing).songs().map { it.path } shouldBe listOf("$primary/Music/a.mp3")
    }

    @Test
    fun `a song only a walk found is kept when its document can't be looked up this time`() = runTest(dispatcher) {
        Documents.lookupError = IllegalStateException("Provider failed")
        val existing = listOf(stored("a.mp3"), storedDocument("Hidden/b.mp3"))

        provider().findSongs(existing).songs().map { it.path } shouldContainExactlyInAnyOrder existing.map { it.path }
    }

    @Test
    fun `a tree this app lost access to is unreadable, so the delete guard holds its songs rather than keeping them for good`() = runTest(dispatcher) {
        Documents.lookupError = SecurityException("Access revoked")
        val existing = listOf(stored("a.mp3"), storedDocument("Hidden/b.mp3"))
        val provider = provider()

        provider.findSongs(existing).songs().map { it.path } shouldBe listOf("$primary/Music/a.mp3")
        provider.unreadableRoots shouldContainExactlyInAnyOrder setOf("$tree/document/", "$primary/Music/")
    }

    @Test
    fun `the songs of a granted folder that was deleted are removed`() = runTest(dispatcher) {
        TaglibMediaProviderTest.FakeMediaProvider.rows = emptyList()
        Documents.files.clear()
        val provider = provider()

        provider.findSongs(listOf(stored("a.mp3", id = 1), storedDocument("Hidden/b.mp3", id = 2))).songs() shouldBe emptyList()
        provider.unreadableRoots shouldBe emptySet()
    }

    @Test
    fun `with one subfolder that can't be listed, only songs whose own document is gone are removed`() = runTest(dispatcher) {
        Documents.unlistable = "primary:Music/Hidden"
        val existing = listOf(stored("a.mp3", id = 1), storedDocument("Hidden/b.mp3", id = 2), storedDocument("Hidden/gone.mp3", id = 3))
        val provider = provider()

        val songs = provider.findSongsThoroughly(existing).songs()

        songs.map { it.path } shouldContainExactlyInAnyOrder listOf("$primary/Music/a.mp3", document("Hidden/b.mp3"))
        provider.unreadableRoots shouldBe emptySet()
    }

    @Test
    fun `the songs on a removed SD card stay, whether or not the folder is walked`() = runTest(dispatcher) {
        // What the external storage provider says about a volume that's gone is what it says about a deleted folder
        Documents.noCursor = true
        val card = DocumentsContract.buildTreeDocumentUri(AUTHORITY, "1234-5678:Music")
        val existing = listOf(stored("a.mp3", id = 1), stored("b.mp3").copy(path = DocumentsContract.buildDocumentUriUsingTree(card, "1234-5678:Music/b.mp3").toString()))
        val provider = provider(includeTree = card)

        listOf(provider.findSongs(existing), provider.findSongsThoroughly(existing)).forEach { import ->
            import.songs().map { it.path } shouldBe listOf("$primary/Music/a.mp3")
            provider.unreadableRoots shouldContainExactlyInAnyOrder setOf("$card/document/", "/storage/1234-5678/Music/")
        }
    }

    @Test
    fun `the songs on an SD card that mounts while the folder is walked stay`() = runTest(dispatcher) {
        val card = DocumentsContract.buildTreeDocumentUri(AUTHORITY, "1234-5678:Music")
        // The walk fails while the card is out; by the time it's over the card is mounted, but its files aren't known yet
        Documents.files += "1234-5678:Music/other.mp3"
        Documents.unlistable = "1234-5678:Music"
        val mountedRoots = {
            if ("1234-5678:Music" in Documents.listed) setOf("$primary/", "/storage/1234-5678/") else setOf("$primary/")
        }
        val path = DocumentsContract.buildDocumentUriUsingTree(card, "1234-5678:Music/b.mp3").toString()
        val provider = provider(includeTree = card, mountedRoots = mountedRoots)

        val songs = provider.findSongsThoroughly(listOf(stored("a.mp3", id = 1), stored("b.mp3").copy(path = path))).songs()

        songs.map { it.path } shouldBe listOf("$primary/Music/a.mp3")
        provider.unreadableRoots shouldContainExactlyInAnyOrder setOf("$card/document/", "/storage/1234-5678/Music/")
    }

    @Test
    fun `a song in a granted folder inside another stays where it's stored when only the inner walk fails`() = runTest(dispatcher) {
        val inner = DocumentsContract.buildTreeDocumentUri(AUTHORITY, "primary:Music/Hidden")
        Documents.unlistableTree = "primary:Music/Hidden"
        val path = DocumentsContract.buildDocumentUriUsingTree(inner, "primary:Music/Hidden/b.mp3").toString()
        val provider = provider(includeTrees = listOf(tree, inner))

        val songs = provider.findSongsThoroughly(listOf(stored("a.mp3", id = 1), stored("b.mp3").copy(path = path))).songs()

        songs.map { it.path } shouldContainExactlyInAnyOrder listOf("$primary/Music/a.mp3", path)
    }

    @Test
    fun `a folder from another provider that can't be listed keeps its songs`() = runTest(dispatcher) {
        val cloud = DocumentsContract.buildTreeDocumentUri("com.example.cloud.documents", "music")
        val existing = listOf(stored("a.mp3", id = 1), stored("b.mp3").copy(path = DocumentsContract.buildDocumentUriUsingTree(cloud, "b").toString()))
        val provider = provider(includeTree = cloud)

        provider.findSongsThoroughly(existing).songs().map { it.path } shouldBe listOf("$primary/Music/a.mp3")
        provider.unreadableRoots shouldBe setOf("$cloud/document/")
    }

    @Test
    fun `a song is kept when its documents provider can't be reached to look it up`() = runTest(dispatcher) {
        // No provider is registered for this authority, as for one that's stopped or uninstalled
        val cloud = DocumentsContract.buildTreeDocumentUri("com.example.cloud.documents", "music")
        val path = DocumentsContract.buildDocumentUriUsingTree(cloud, "b").toString()

        val songs = provider(includeTree = cloud).findSongs(listOf(stored("a.mp3", id = 1), stored("b.mp3").copy(path = path))).songs()

        songs.map { it.path } shouldContainExactlyInAnyOrder listOf("$primary/Music/a.mp3", path)
    }

    @Test
    fun `a cloud folder's song is kept when its provider answers with no cursor`() = runTest(dispatcher) {
        Documents.noCursor = true

        cloudScanKeepsSong()
    }

    @Test
    fun `a cloud folder's song is kept when its provider throws IllegalArgumentException`() = runTest(dispatcher) {
        Documents.lookupError = IllegalArgumentException("Not a child")

        cloudScanKeepsSong()
    }

    @Test
    fun `a cloud folder's song is removed when its provider answers with an empty cursor`() = runTest(dispatcher) {
        Documents.emptyCursor = true

        val songs = cloudProvider().findSongs(listOf(stored("a.mp3", id = 1), cloudSong())).songs()

        songs.map { it.path } shouldBe listOf("$primary/Music/a.mp3")
    }

    @Test
    fun `a song on a mounted volume is removed when its lookup throws IllegalArgumentException`() = runTest(dispatcher) {
        Documents.lookupError = IllegalArgumentException("Not a child")

        val songs = provider().findSongs(listOf(stored("a.mp3"), storedDocument("Hidden/b.mp3"))).songs()

        songs.map { it.path } shouldBe listOf("$primary/Music/a.mp3")
    }

    @Test
    fun `an include tree missing from the persisted grants is unreadable and isn't queried`() = runTest(dispatcher) {
        TaglibMediaProviderTest.FakeMediaProvider.rows = emptyList()
        val provider = provider(granted = emptyList())

        provider.findSongs(listOf(storedDocument("Hidden/b.mp3"))).songs() shouldBe emptyList()
        provider.unreadableRoots shouldContainExactlyInAnyOrder setOf("$tree/document/", "$primary/Music/")
        Documents.listed.toList() shouldBe emptyList()
        Documents.lookedUp.toList() shouldBe emptyList()
    }

    @Test
    fun `a song MediaStore stops listing is moved to its document URI, keeping its row`() = runTest(dispatcher) {
        // MediaStore still lists another file, so it isn't reindexing
        TaglibMediaProviderTest.FakeMediaProvider.rows = listOf(arrayOf(3L, "$primary/Music/c.mp3", "c.mp3", 10L, MODIFIED / 1000, "audio/mpeg", 1000L))
        val existing = listOf(stored("a.mp3", id = 1), stored("Hidden/b.mp3", id = 2))
        Documents.files -= "primary:Music/a.mp3"

        val remaps = provider().remapLegacySongs(existing)

        // a.mp3 is gone, so it keeps its path for the import to remove
        remaps shouldBe listOf(SongPathRemap(songId = 2, path = document("Hidden/b.mp3")))
    }

    @Test
    fun `while MediaStore lists nothing at all, songs keep their file paths rather than moving and moving back`() = runTest(dispatcher) {
        TaglibMediaProviderTest.FakeMediaProvider.rows = emptyList()
        val existing = listOf(stored("a.mp3", id = 1), stored("Hidden/b.mp3", id = 2))
        val provider = provider()

        provider.remapLegacySongs(existing) shouldBe emptyList()

        val songs = provider.findSongs(existing).songs()
        songs.map { it.path } shouldContainExactlyInAnyOrder existing.map { it.path }
        songs.map { it.name } shouldContainExactlyInAnyOrder existing.map { it.name }
        read.toList() shouldBe emptyList()
    }

    @Test
    fun `findSongs uses the listing the remap read, so a file MediaStore lists in between isn't found under its other path`() = runTest(dispatcher) {
        val provider = provider()
        val existing = listOf(stored("a.mp3", id = 1), stored("Hidden/b.mp3", id = 2))

        val remaps = provider.remapLegacySongs(existing)
        remaps shouldBe listOf(SongPathRemap(songId = 2, path = document("Hidden/b.mp3")))
        // MediaStore indexes b.mp3 between the remap and findSongs
        TaglibMediaProviderTest.FakeMediaProvider.rows += listOf(arrayOf(2L, "$primary/Music/Hidden/b.mp3", "b.mp3", 10L, MODIFIED / 1000, "audio/mpeg", 1000L))

        val songs = provider.findSongs(listOf(stored("a.mp3", id = 1), storedDocument("Hidden/b.mp3", id = 2))).songs()

        // Found where the remap moved it, so the import updates its row rather than replacing it
        songs.map { it.path } shouldContainExactlyInAnyOrder listOf("$primary/Music/a.mp3", document("Hidden/b.mp3"))
        songs.map { it.name } shouldContainExactlyInAnyOrder listOf("Stored a.mp3", "Stored Hidden/b.mp3")
        TaglibMediaProviderTest.FakeMediaProvider.audioQueries.get() shouldBe 1
    }

    @Test
    fun `the next import lists MediaStore again`() = runTest(dispatcher) {
        val provider = provider()
        val existing = listOf(stored("a.mp3", id = 1), stored("Hidden/b.mp3", id = 2))
        provider.remapLegacySongs(existing)
        provider.findSongs(existing).songs()

        provider.findSongs(existing).songs()

        TaglibMediaProviderTest.FakeMediaProvider.audioQueries.get() shouldBe 2
    }

    @Test
    fun `a song only a walk found is moved to its file path once MediaStore lists it, and found once`() = runTest(dispatcher) {
        TaglibMediaProviderTest.FakeMediaProvider.rows += listOf(arrayOf(2L, "$primary/Music/Hidden/b.mp3", "b.mp3", 10L, MODIFIED / 1000, "audio/mpeg", 1000L))
        val provider = provider()
        val walked = storedDocument("Hidden/b.mp3", id = 2)

        val remaps = provider.remapLegacySongs(listOf(stored("a.mp3", id = 1), walked))
        remaps shouldBe listOf(SongPathRemap(songId = 2, path = "$primary/Music/Hidden/b.mp3"))

        val existing = listOf(stored("a.mp3", id = 1), walked.copy(path = "$primary/Music/Hidden/b.mp3"))
        val songs = provider.findSongsThoroughly(existing).songs()
        songs.map { it.path } shouldContainExactlyInAnyOrder listOf("$primary/Music/a.mp3", "$primary/Music/Hidden/b.mp3")
        read.toList() shouldBe emptyList()
    }

    @Test
    fun `a song only a walk found that MediaStore lists isn't found twice, even before it's moved`() = runTest(dispatcher) {
        TaglibMediaProviderTest.FakeMediaProvider.rows += listOf(arrayOf(2L, "$primary/Music/Hidden/b.mp3", "b.mp3", 10L, MODIFIED / 1000, "audio/mpeg", 1000L))

        val songs = provider().findSongs(listOf(stored("a.mp3"), storedDocument("Hidden/b.mp3"))).songs()

        // MediaStore's listing reads it (which this test's MediaStore can't open); the stored document isn't looked up as well
        songs.none { it.path == document("Hidden/b.mp3") } shouldBe true
        Documents.lookedUp.toList() shouldBe emptyList()
    }

    @Test
    fun `a playlist in a folder MediaStore skips is found by a thorough import's walk`() = runTest(dispatcher) {
        val provider = provider()
        val songs = provider.findSongsThoroughly(listOf(stored("a.mp3"))).songs()

        val playlists =
            provider.findPlaylists(songs)
                .filterIsInstance<FlowEvent.Success<PlaylistListing>>()
                .first()
                .result
                .playlists

        playlists.map { it.externalId } shouldBe listOf(Uri.fromFile(File("$primary/Music/Hidden/x.m3u")).toString())
    }

    private fun provider(
        includeTree: Uri = tree,
        includeTrees: List<Uri> = listOf(includeTree),
        granted: List<Uri> = includeTrees,
        mountedRoots: () -> Set<String> = { setOf("$primary/") }
    ) = TaglibMediaProvider(context, kTagLibWithoutNativeLibrary(), scanner, tagReadGuard, dispatcher, grantedTrees = { granted }, mountedRoots = mountedRoots) {
        ScannerFolders(filter = FolderFilter(includes = listOf("$primary/Music", "/storage/1234-5678/Music")), includeTrees = includeTrees)
    }

    private suspend fun cloudScanKeepsSong() {
        val songs = cloudProvider().findSongs(listOf(stored("a.mp3", id = 1), cloudSong())).songs()

        songs.map { it.path } shouldContainExactlyInAnyOrder listOf("$primary/Music/a.mp3", cloudSong().path)
    }

    private fun cloudProvider(): TaglibMediaProvider {
        Robolectric.setupContentProvider(Documents::class.java, CLOUD_AUTHORITY)
        return provider(includeTree = cloudTree)
    }

    private fun cloudSong() = stored("b.mp3").copy(path = DocumentsContract.buildDocumentUriUsingTree(cloudTree, "b").toString())

    private suspend fun Flow<FlowEvent<List<Song>, *>>.songs(): List<Song> = filterIsInstance<FlowEvent.Success<List<Song>>>().first().result

    // KTagLib's constructor loads the native library, which a JVM test can't; the fake scanner never reads through it
    private fun kTagLibWithoutNativeLibrary(): KTagLib {
        val unsafe = Class.forName("sun.misc.Unsafe").getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null) as sun.misc.Unsafe
        return unsafe.allocateInstance(KTagLib::class.java) as KTagLib
    }

    private fun document(name: String) = DocumentsContract.buildDocumentUriUsingTree(tree, "primary:Music/$name").toString()

    private fun storedDocument(
        name: String,
        id: Long = 5
    ) = stored(name, id).copy(path = document(name))

    private fun stored(
        name: String,
        id: Long = 5
    ) = Song(
        id = id,
        name = "Stored $name",
        albumArtist = null,
        artists = emptyList(),
        album = null,
        track = null,
        disc = null,
        duration = 0,
        date = null,
        genres = emptyList(),
        path = "$primary/Music/$name",
        size = 10,
        mimeType = "audio/mpeg",
        lastModified = Instant.fromEpochMilliseconds(MODIFIED / 1000 * 1000),
        lastPlayed = null,
        lastCompleted = null,
        playCount = 0,
        playbackPosition = 0,
        blacklisted = false,
        mediaProvider = MediaProviderType.Shuttle,
        lyrics = null,
        grouping = null,
        bitRate = null,
        bitDepth = null,
        sampleRate = null,
        channelCount = null
    )

    private fun audioFile(
        path: String,
        node: DocumentNode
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

    /** The external storage documents provider over [files], whose folders are those the ids imply. */
    class Documents : ContentProvider() {
        companion object {
            val files: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

            // Folders whose children were listed, and single documents looked up
            val listed: MutableList<String> = Collections.synchronizedList(mutableListOf())
            val lookedUp: MutableList<String> = Collections.synchronizedList(mutableListOf())

            // What a lookup throws: a SecurityException once access to the tree was lost, or another failure
            @Volatile
            var lookupError: RuntimeException? = null

            // As the external storage provider answers for a volume that's gone
            @Volatile
            var noCursor = false

            // As a provider that answers normally says a looked-up document doesn't exist
            @Volatile
            var emptyCursor = false

            // A folder whose children the provider answers with no cursor
            @Volatile
            var unlistable: String? = null

            // A granted tree none of whose folders can be listed, though the same folders can be through another tree
            @Volatile
            var unlistableTree: String? = null
        }

        override fun onCreate() = true

        override fun query(
            uri: Uri,
            projection: Array<out String>?,
            selection: String?,
            selectionArgs: Array<out String>?,
            sortOrder: String?
        ): Cursor? {
            if (noCursor) return null
            val cursor = MatrixCursor(projection)
            val documentId = DocumentsContract.getDocumentId(uri)
            val folders = files.flatMap { file -> file.split('/').dropLast(1).runningReduce { folder, name -> "$folder/$name" } }.toSet()
            if (uri.pathSegments.last() == "children") {
                listed += documentId
                if (documentId == unlistable || DocumentsContract.getTreeDocumentId(uri) == unlistableTree) return null
                (files + folders).filter { id -> id != documentId && id.substringBeforeLast('/') == documentId }.forEach { id -> cursor.addRow(row(projection!!, id, id in folders)) }
            } else if (documentId in folders || documentId.endsWith(":")) {
                // A volume's root document ("primary:") exists even with nothing in it
                cursor.addRow(row(projection!!, documentId, dir = true))
            } else {
                lookedUp += documentId
                lookupError?.let { error -> throw error }
                if (emptyCursor) return cursor
                // As the real provider does for a document whose file is gone
                if (documentId !in files) return null
                cursor.addRow(row(projection!!, documentId, dir = false))
            }
            return cursor
        }

        private fun row(
            projection: Array<out String>,
            id: String,
            dir: Boolean
        ): Array<Any?> = projection.map<String, Any?> { column ->
            when (column) {
                DocumentsContract.Document.COLUMN_DOCUMENT_ID -> id

                DocumentsContract.Document.COLUMN_DISPLAY_NAME -> id.substringAfterLast('/')

                DocumentsContract.Document.COLUMN_MIME_TYPE -> if (dir) {
                    DocumentsContract.Document.MIME_TYPE_DIR
                } else if (id.endsWith(".m3u")) {
                    "audio/x-mpegurl"
                } else {
                    "audio/mpeg"
                }

                DocumentsContract.Document.COLUMN_LAST_MODIFIED -> MODIFIED

                DocumentsContract.Document.COLUMN_SIZE -> 10L

                else -> null
            }
        }.toTypedArray()

        // Every document read is a playlist naming a.mp3
        override fun openFile(
            uri: Uri,
            mode: String
        ): ParcelFileDescriptor {
            @Suppress("DEPRECATION")
            val song = "${android.os.Environment.getExternalStorageDirectory().path}/Music/a.mp3"
            val file = File.createTempFile("playlist", ".m3u").apply { writeText("#EXTM3U\n$song\n") }
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        }

        override fun getType(uri: Uri): String? = null

        override fun insert(
            uri: Uri,
            values: ContentValues?
        ): Uri? = null

        override fun delete(
            uri: Uri,
            selection: String?,
            selectionArgs: Array<out String>?
        ) = 0

        override fun update(
            uri: Uri,
            values: ContentValues?,
            selection: String?,
            selectionArgs: Array<out String>?
        ) = 0
    }
}
