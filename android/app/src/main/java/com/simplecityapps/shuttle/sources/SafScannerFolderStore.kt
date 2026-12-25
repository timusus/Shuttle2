package com.simplecityapps.shuttle.sources

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import com.simplecityapps.imageloading.ArtworkImageLoader
import com.simplecityapps.localmediaprovider.local.provider.mountedVolumeRoots
import com.simplecityapps.localmediaprovider.local.provider.taglib.FolderFilter
import com.simplecityapps.localmediaprovider.local.provider.taglib.ScannerFolders
import com.simplecityapps.localmediaprovider.local.provider.taglib.isVolumeMounted
import com.simplecityapps.saf.SafDirectoryHelper
import com.simplecityapps.shuttle.di.AppCoroutineScope
import com.simplecityapps.shuttle.di.ApplicationContext
import com.simplecityapps.shuttle.di.IoDispatcher
import com.simplecityapps.shuttle.storage.externalStorageTreeFolder
import com.simplecityapps.shuttle.ui.screens.sources.FolderKind
import com.simplecityapps.shuttle.ui.screens.sources.FolderLists
import com.simplecityapps.shuttle.ui.screens.sources.ScannerFolderStore
import com.simplecityapps.shuttle.ui.screens.sources.SourceFolder
import com.simplecityapps.shuttle.ui.screens.sources.SourcesSettings
import dev.zacsweers.metro.AppScope
import dev.zacsweers.metro.Inject
import dev.zacsweers.metro.SingleIn
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Keeps folders listed after their SAF grant is revoked; live grants are adopted as includes only once.
 *
 * Tree URIs are matched by their authority and tree document id rather than their string form, so the same folder
 * granted again under a differently encoded URI replaces its entry instead of being listed twice.
 *
 * Every read-modify-write of the folder settings, and every publish to [folders], runs under [lock]. The settings
 * are written nowhere else, so a scan reading the folders while the user edits Sources can't clobber an add or a
 * remove, and a stale [load] can't overwrite a newer one in [folders]. The methods are plain blocking calls (the
 * scanner reads [scannerFolders] synchronously), hence a JVM monitor rather than a coroutine `Mutex`.
 */
@SingleIn(AppScope::class)
class SafScannerFolderStore @Inject constructor(
    @ApplicationContext private val context: Context,
    private val settings: SourcesSettings,
    private val artworkImageLoader: Lazy<ArtworkImageLoader>,
    @AppCoroutineScope private val appScope: CoroutineScope,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher
) : ScannerFolderStore {
    private val lock = Any()

    internal var mountedRoots: () -> Set<String> = { mountedVolumeRoots(context) }

    /** The latest search for the granted folders, which [folders] doesn't wait for. */
    internal var folderCheck: Job? = null
        private set

    /** Tree keys of the granted folders the last search couldn't find. */
    private var missing = emptySet<String>()

    init {
        synchronized(lock) { adoptPreexistingGrants() }
    }

    private val _folders = MutableStateFlow(synchronized(lock) { load() })
    override val folders: StateFlow<FolderLists> = _folders.asStateFlow()

    init {
        checkFolders()
    }

    /** What [com.simplecityapps.localmediaprovider.local.provider.taglib.TaglibMediaProvider] scans. */
    fun scannerFolders(): ScannerFolders {
        val (lists, removed) = synchronized(lock) { load() to settings.removedFolders.value }
        val includePaths = lists.includes.mapNotNull { it.path }
        return ScannerFolders(
            // Includes that all lack a path must not read as an empty list, which means "everything"
            filter = FolderFilter(includes = includePaths, excludes = lists.excludes.mapNotNull { it.path }, includesTreesOnly = lists.includes.isNotEmpty() && includePaths.isEmpty()),
            includeTrees = lists.includes.mapNotNull { folder -> folder.uri?.let(Uri::parse) },
            extraTrees = lists.extras.mapNotNull { folder -> folder.uri?.let(Uri::parse) },
            removedTrees = removed.map(Uri::parse)
        )
    }

    override fun add(kind: FolderKind, treeUri: String): Boolean {
        val uri = Uri.parse(treeUri)
        when (kind) {
            FolderKind.Include, FolderKind.Extra -> {
                try {
                    context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                } catch (e: SecurityException) {
                    Timber.e(e, "Couldn't keep access to $treeUri")
                    return false
                }
                synchronized(lock) {
                    val preference = if (kind == FolderKind.Extra) settings.extraFolders else settings.includedFolders
                    preference.value = preference.value.withTree(treeUri)
                    val key = treeKey(treeUri)
                    settings.removedFolders.value = settings.removedFolders.value.filterNot { treeKey(it) == key }
                }
                // The grant can reveal folder art where a fallback image is already cached; only trees with a path can
                if (uri.folderPath() != null) appScope.launch { artworkImageLoader.value.clearCache() }
            }

            FolderKind.Exclude -> {
                val path = uri.folderPath() ?: return false
                synchronized(lock) {
                    settings.excludedFolders.value = (settings.excludedFolders.value + path).distinct()
                }
            }
        }
        refresh()
        return true
    }

    override fun remove(kind: FolderKind, folder: SourceFolder) {
        synchronized(lock) {
            when (kind) {
                FolderKind.Include, FolderKind.Extra -> folder.uri?.let { treeUri ->
                    val key = treeKey(treeUri)
                    val preference = if (kind == FolderKind.Extra) settings.extraFolders else settings.includedFolders
                    preference.value = preference.value.filterNot { treeKey(it) == key }
                    // The same tree may still be listed as the other kind, which needs the grant kept
                    val stillListed = (settings.includedFolders.value + settings.extraFolders.value).any { treeKey(it) == key }
                    if (!stillListed) {
                        releaseGrants(key)
                        settings.removedFolders.value = settings.removedFolders.value.withTree(treeUri)
                    }
                }

                FolderKind.Exclude -> settings.excludedFolders.value = settings.excludedFolders.value - folder.path.orEmpty()
            }
        }
        refresh()
    }

    override fun refresh() {
        synchronized(lock) { _folders.value = load() }
        checkFolders()
    }

    private fun checkFolders() {
        synchronized(lock) {
            folderCheck?.cancel()
            folderCheck = appScope.launch(ioDispatcher) {
                val lists = synchronized(lock) { load() }
                val gone = (lists.includes + lists.extras).filter { it.hasAccess }.mapNotNull { it.uri }.filter { isGone(Uri.parse(it)) }
                synchronized(lock) {
                    ensureActive()
                    missing = gone.map(::treeKey).toSet()
                    _folders.value = load()
                }
            }
        }
    }

    /** Whether [tree]'s folder has been moved or deleted, by the rule a scan uses before dropping songs. */
    private suspend fun isGone(tree: Uri): Boolean {
        val path = tree.folderPath() ?: return false
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val lookup = SafDirectoryHelper(ioDispatcher).findDocument(context.contentResolver, root)
        if (lookup != SafDirectoryHelper.DocumentLookup.Missing && lookup != SafDirectoryHelper.DocumentLookup.Unconfirmed) return false
        // Asked after the lookup, so a card pulled during it doesn't read as deleted
        @Suppress("DEPRECATION")
        val mounted = isVolumeMounted(tree, Environment.getExternalStorageDirectory().path, mountedRoots())
        return mounted == true && !File(path).exists()
    }

    /** Adopts the live grants of an earlier install as includes, the first time only. Call under [lock]. */
    private fun adoptPreexistingGrants() {
        if (settings.includedFoldersMigrated.value) return
        val tracked = (settings.includedFolders.value + settings.extraFolders.value).map(::treeKey).toSet()
        val untracked = liveGrants().filterNot { treeKey(it) in tracked }
        if (untracked.isNotEmpty()) {
            settings.includedFolders.value = untracked.fold(settings.includedFolders.value) { folders, treeUri -> folders.withTree(treeUri) }
        }
        settings.includedFoldersMigrated.value = true
    }

    /** The folders as persisted, each flagged by whether its grant is still held. Only reads. Call under [lock]. */
    private fun load(): FolderLists {
        val liveKeys = liveGrants().map(::treeKey).toSet()
        return FolderLists(
            includes = settings.includedFolders.value.map { it.toSourceFolder(hasAccess = treeKey(it) in liveKeys) },
            excludes = settings.excludedFolders.value.map { path -> SourceFolder(uri = null, path = path, name = path.substringAfterLast('/')) },
            extras = settings.extraFolders.value.map { it.toSourceFolder(hasAccess = treeKey(it) in liveKeys) }
        ).let { lists ->
            lists.copy(includes = lists.includes.map(::flagMissing), extras = lists.extras.map(::flagMissing))
        }
    }

    private fun flagMissing(folder: SourceFolder): SourceFolder = folder.copy(missing = folder.hasAccess && folder.uri?.let(::treeKey) in missing)

    private fun liveGrants(): List<String> = context.contentResolver.persistedUriPermissions
        .filter { permission -> permission.isReadPermission || permission.isWritePermission }
        .map { permission -> permission.uri.toString() }

    /** Releases every grant held on the tree [key] names, under whichever URI form it was taken. */
    private fun releaseGrants(key: String) {
        liveGrants().filter { treeKey(it) == key }.forEach { treeUri ->
            runCatching { context.contentResolver.releasePersistableUriPermission(Uri.parse(treeUri), Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }
                .onFailure { Timber.w(it, "Couldn't release $treeUri") }
        }
    }

    /** [treeUri] with its tree listed once, under [treeUri]'s form, in place of any other form of the same tree. */
    private fun List<String>.withTree(treeUri: String): List<String> {
        val key = treeKey(treeUri)
        return if (any { treeKey(it) == key }) {
            map { if (treeKey(it) == key) treeUri else it }.distinctBy(::treeKey)
        } else {
            distinctBy(::treeKey) + treeUri
        }
    }

    /** Identifies a tree by its provider and decoded tree document id, whatever encoding its URI string uses. */
    private fun treeKey(treeUri: String): String {
        val uri = Uri.parse(treeUri)
        val treeDocumentId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull() ?: return treeUri
        return "${uri.authority}/$treeDocumentId"
    }

    private fun String.toSourceFolder(hasAccess: Boolean): SourceFolder {
        val uri = Uri.parse(this)
        val path = uri.folderPath()
        val name = path?.substringAfterLast('/')
            ?: runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull()?.substringAfterLast(':')?.substringAfterLast('/')
            ?: this
        return SourceFolder(uri = this, path = path, name = name, hasAccess = hasAccess)
    }

    private fun Uri.folderPath(): String? {
        val treeDocumentId = runCatching { DocumentsContract.getTreeDocumentId(this) }.getOrNull() ?: return null
        @Suppress("DEPRECATION")
        return externalStorageTreeFolder(authority, treeDocumentId, Environment.getExternalStorageDirectory().path)
    }
}
