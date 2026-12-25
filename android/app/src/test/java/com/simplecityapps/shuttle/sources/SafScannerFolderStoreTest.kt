package com.simplecityapps.shuttle.sources

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import com.simplecityapps.imageloading.ArtworkImageLoader
import com.simplecityapps.shuttle.persistence.SharedPreferencesKeyValueStore
import com.simplecityapps.shuttle.settings.SettingsStore
import com.simplecityapps.shuttle.settings.defaultSharedPreferences
import com.simplecityapps.shuttle.ui.screens.sources.FolderKind
import com.simplecityapps.shuttle.ui.screens.sources.SourcesSettings
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/**
 * The folders Sources lists follow the folder grants the system holds, but one revoked outside the app stays
 * listed and flagged (#479) rather than disappearing.
 */
@RunWith(RobolectricTestRunner::class)
class SafScannerFolderStoreTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val settings = SourcesSettings(SettingsStore(SharedPreferencesKeyValueStore(context.defaultSharedPreferences().apply { edit().clear().commit() })))

    private var artworkCacheClears = 0

    private val artwork = object : ArtworkImageLoader {
        override fun loadBitmap(
            data: Any,
            width: Int,
            height: Int,
            options: List<ArtworkImageLoader.Options>,
            onCompletion: (Bitmap?) -> Unit
        ): ArtworkImageLoader.Request = error("Not used")

        override suspend fun loadBitmap(data: Any): ByteArray? = error("Not used")

        override suspend fun clearCache() {
            artworkCacheClears++
        }
    }

    // Lazy, so a test can hold a grant before the first store (the one that migrates) is created
    private val store by lazy { createStore() }

    private fun createStore() = SafScannerFolderStore(context, settings, lazyOf(artwork), CoroutineScope(Dispatchers.Unconfined), Dispatchers.Unconfined)

    private val music = "content://com.android.externalstorage.documents/tree/primary%3AMusic"
    private val podcasts = "content://com.android.externalstorage.documents/tree/primary%3APodcasts"

    private val cloud = "content://com.example.cloud.documents/tree/folder1"

    private fun grant(treeUri: String) = context.contentResolver.takePersistableUriPermission(Uri.parse(treeUri), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)

    private fun revoke(treeUri: String) = context.contentResolver.releasePersistableUriPermission(Uri.parse(treeUri), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)

    private val storageRoot = android.os.Environment.getExternalStorageDirectory().path

    /** The folders as listed once the store has looked for them, with these volumes mounted and nothing from the provider. */
    private fun missingAfterCheck(mounted: Set<String>, tree: String = music, answers: Boolean = true): List<Boolean> {
        org.robolectric.Robolectric.setupContentProvider(EmptyDocumentsProvider::class.java, Uri.parse(tree).authority).answers = answers
        store.mountedRoots = { mounted }
        store.add(FolderKind.Include, tree)
        kotlinx.coroutines.runBlocking { store.folderCheck?.join() }
        return store.folders.value.includes.map { it.missing }
    }

    @Test
    fun `a granted folder that is gone from a mounted volume is missing`() {
        missingAfterCheck(mounted = setOf("$storageRoot/")) shouldBe listOf(true)
    }

    @Test
    fun `a folder on an unmounted card is not missing`() {
        missingAfterCheck(mounted = emptySet()) shouldBe listOf(false)
    }

    @Test
    fun `a folder that is still there is not missing`() {
        java.io.File(storageRoot, "Music").mkdirs()

        missingAfterCheck(mounted = setOf("$storageRoot/")) shouldBe listOf(false)
    }

    @Test
    fun `a folder the storage provider won't answer for is missing once its volume is mounted without it`() {
        missingAfterCheck(mounted = setOf("$storageRoot/"), answers = false) shouldBe listOf(true)
    }

    @Test
    fun `a cloud folder its provider says is gone is missing`() {
        missingAfterCheck(mounted = setOf("$storageRoot/"), tree = cloud) shouldBe listOf(true)
    }

    @Test
    fun `a cloud folder whose provider gives no answer is not missing - it may be offline`() {
        missingAfterCheck(mounted = setOf("$storageRoot/"), tree = cloud, answers = false) shouldBe listOf(false)
    }

    /** Has no documents: says so, or throws as the external storage provider does when it doesn't [answers]. */
    class EmptyDocumentsProvider : android.content.ContentProvider() {
        var answers = true

        override fun onCreate() = true

        override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): android.database.Cursor {
            require(answers) { "No such document" }
            return android.database.MatrixCursor(projection.orEmpty())
        }

        override fun getType(uri: Uri): String? = null

        override fun insert(uri: Uri, values: android.content.ContentValues?): Uri? = null

        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = 0

        override fun update(uri: Uri, values: android.content.ContentValues?, selection: String?, selectionArgs: Array<out String>?) = 0
    }

    @Test
    fun `a picked folder is kept as an include, with access`() {
        store.add(FolderKind.Include, music) shouldBe true

        store.folders.value.includes.map { it.uri to it.hasAccess } shouldBe listOf(music to true)
    }

    @Test
    fun `a grant revoked outside the app flags its folder as needing access, on the next refresh`() {
        store.add(FolderKind.Include, music)

        revoke(music)
        store.refresh()

        store.folders.value.includes.map { it.uri to it.hasAccess } shouldBe listOf(music to false)
    }

    @Test
    fun `re-adding a flagged folder restores its access without duplicating it`() {
        store.add(FolderKind.Include, music)
        revoke(music)
        store.refresh()

        store.add(FolderKind.Include, music)

        store.folders.value.includes.map { it.uri to it.hasAccess } shouldBe listOf(music to true)
    }

    @Test
    fun `removing a flagged folder drops it, even without a live grant`() {
        store.add(FolderKind.Include, music)
        revoke(music)
        store.refresh()

        store.remove(FolderKind.Include, store.folders.value.includes.single())

        store.folders.value.includes shouldBe emptyList()
    }

    @Test
    fun `a grant already held before the folder was tracked as an include is adopted on load`() {
        grant(music)

        val migrated = createStore()

        migrated.folders.value.includes.map { it.uri to it.hasAccess } shouldBe listOf(music to true)
    }

    @Test
    fun `an extra folder's revoked grant is flagged the same way as an include`() {
        store.add(FolderKind.Extra, music)

        revoke(music)
        store.refresh()

        store.folders.value.extras.map { it.uri to it.hasAccess } shouldBe listOf(music to false)
    }

    @Test
    fun `a removed folder whose grant couldn't be released isn't adopted again`() {
        store.add(FolderKind.Include, music)
        store.remove(FolderKind.Include, store.folders.value.includes.single())
        // As if the release had failed: the grant is still held
        grant(music)

        store.refresh()
        store.folders.value.includes shouldBe emptyList()
        createStore().folders.value.includes shouldBe emptyList()
    }

    @Test
    fun `picking a folder again reloads artwork that was cached without reading it`() {
        store.add(FolderKind.Include, music)
        artworkCacheClears = 0

        store.add(FolderKind.Include, music)

        artworkCacheClears shouldBe 1
    }

    @Test
    fun `picking a folder outside external storage keeps cached artwork`() {
        store.add(FolderKind.Include, "content://com.android.providers.downloads.documents/tree/downloads")

        artworkCacheClears shouldBe 0
    }

    @Test
    fun `a user who removed every folder keeps an empty list across launches`() {
        grant(music)
        store.remove(FolderKind.Include, store.folders.value.includes.single())
        grant(podcasts)

        createStore().folders.value.includes shouldBe emptyList()
    }

    @Test
    fun `a grant taken after the migration isn't made a scan root`() {
        store.add(FolderKind.Include, music)
        grant(podcasts)

        store.refresh()

        store.folders.value.includes.map { it.uri } shouldBe listOf(music)
        store.scannerFolders().filter.includes shouldBe listOf(store.folders.value.includes.single().path)
    }

    @Test
    fun `an include list of only path-less folders doesn't import everything`() {
        val downloads = "content://com.android.providers.downloads.documents/tree/downloads"
        store.add(FolderKind.Include, downloads)

        val folders = store.scannerFolders()

        folders.filter.includes shouldBe emptyList()
        folders.filter.accepts("/storage/emulated/0/Music/a.mp3") shouldBe false
        folders.includeTrees shouldBe listOf(Uri.parse(downloads))
    }

    @Test
    fun `re-granting a flagged folder under another form of its URI restores it without duplicating it`() {
        store.add(FolderKind.Include, music)
        revoke(music)
        store.refresh()

        val sameFolder = "content://com.android.externalstorage.documents/tree/primary:Music"
        store.add(FolderKind.Include, sameFolder)

        store.folders.value.includes.map { it.uri to it.hasAccess } shouldBe listOf(sameFolder to true)
    }

    @Test
    fun `a removed include or extra folder is passed to the scanner as removed until it is added again`() {
        store.add(FolderKind.Include, music)
        store.add(FolderKind.Extra, podcasts)

        store.remove(FolderKind.Include, store.folders.value.includes.single())
        store.remove(FolderKind.Extra, store.folders.value.extras.single())
        store.scannerFolders().removedTrees.map { it.toString() } shouldBe listOf(music, podcasts)

        store.add(FolderKind.Include, music)
        store.scannerFolders().removedTrees.map { it.toString() } shouldBe listOf(podcasts)
    }

    @Test
    fun `a folder removed, added and removed again is passed as removed once`() {
        store.add(FolderKind.Include, music)
        store.remove(FolderKind.Include, store.folders.value.includes.single())
        store.add(FolderKind.Include, music)
        store.remove(FolderKind.Include, store.folders.value.includes.single())

        store.scannerFolders().removedTrees.map { it.toString() } shouldBe listOf(music)
    }

    @Test
    fun `a folder still listed as the other kind is not removed`() {
        store.add(FolderKind.Include, music)
        store.add(FolderKind.Extra, music)

        store.remove(FolderKind.Extra, store.folders.value.extras.single())

        store.scannerFolders().removedTrees shouldBe emptyList()
    }
}
