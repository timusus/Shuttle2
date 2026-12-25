package com.simplecityapps.localmediaprovider.local.provider.taglib

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import com.simplecityapps.saf.SafDirectoryHelper
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.storage.externalStorageTreeFolder

/**
 * The folders the S2 scanner covers, read at the start of each import: [filter] limits MediaStore's audio rows;
 * [includeTrees] are the SAF trees of the included folders, walked when MediaStore's listing of them can't be trusted
 * alone; and [extraTrees] are SAF trees always walked directly, for folders MediaStore skips (`.nomedia`) or formats it
 * doesn't index. [removedTrees] are the include and extra trees the user removed and hasn't added again, whose legacy
 * songs go with them ([legacySongPaths]).
 */
data class ScannerFolders(
    val filter: FolderFilter = FolderFilter(),
    val includeTrees: List<Uri> = emptyList(),
    val extraTrees: List<Uri> = emptyList(),
    val removedTrees: List<Uri> = emptyList()
)

/**
 * The paths of [songs] the old scanner stored under a document URI of a tree that is none of the current include or extra
 * trees, which an import keeps until the user removes or excludes their folder. A song under a current tree is read by
 * this scanner, so its file being gone means it's gone; one whose folder can't be told from its id stays.
 */
internal fun legacySongPaths(
    songs: List<Song>,
    folders: ScannerFolders,
    primaryStoragePath: String
): Set<String> {
    val currentTrees = (folders.includeTrees + folders.extraTrees).mapTo(HashSet(), ::treeKey)
    val removedTrees = folders.removedTrees.mapTo(HashSet(), ::treeKey)
    val takenOut = FolderFilter(excludes = folders.filter.excludes + folders.removedTrees.mapNotNull { tree -> treeFolder(tree, primaryStoragePath) })
    val currentFolders = (folders.includeTrees + folders.extraTrees).mapNotNull { tree -> treeFolder(tree, primaryStoragePath) }
    val userExcludes = FolderFilter(excludes = folders.filter.excludes)
    return songs.mapNotNullTo(HashSet()) { song ->
        if (legacyLocation(song.path) == null) return@mapNotNullTo null
        val songTree = treeKey(Uri.parse(song.path))
        if (songTree in currentTrees) return@mapNotNullTo null
        val filePath = songFilePath(song.path, primaryStoragePath)
        // A folder still included covers the song even when the tree its URI names was removed
        val covered = filePath != null && currentFolders.any { folder -> filePath.startsWith("$folder/") }
        val removed =
            if (covered) {
                !userExcludes.accepts(filePath!!)
            } else {
                songTree in removedTrees || (filePath != null && !takenOut.accepts(filePath))
            }
        song.path.takeUnless { removed }
    }
}

/** A tree by its authority and document id, which is the same however the grant that names it was encoded. */
internal fun treeKey(tree: Uri): String = "${tree.authority}/${try {
    DocumentsContract.getTreeDocumentId(tree)
} catch (e: IllegalArgumentException) {
    tree.toString()
}}"

/**
 * Whether MediaStore indexes the volume holding the tree at [treeDocumentId] (`primary:Music`, `1234-5678:Music`): shared
 * storage always, any other volume (an SD card, a USB drive) only if it's among [mediaStoreVolumes], which name volumes by
 * their lowercase uuid.
 */
internal fun mediaStoreIndexesTree(
    treeDocumentId: String,
    mediaStoreVolumes: Set<String>
): Boolean {
    val root = treeDocumentId.substringBefore(':')
    return root == "primary" || root == "home" || root.lowercase() in mediaStoreVolumes
}

/** The folder of [tree] if it has a file path (it's on a volume of the external storage provider), else null. */
internal fun treeFolder(
    tree: Uri,
    primaryStoragePath: String
): String? = try {
    externalStorageTreeFolder(tree.authority, DocumentsContract.getTreeDocumentId(tree), primaryStoragePath)
} catch (e: IllegalArgumentException) {
    null
}

/**
 * Whether the storage volume holding [tree] is mounted; null for a tree that isn't on one, such as a cloud provider's.
 * Only true lets a folder or file that can't be found count as deleted: otherwise it looks the same as an offline one.
 */
fun isVolumeMounted(
    tree: Uri,
    primaryStoragePath: String,
    mountedRoots: Set<String>
): Boolean? = treeFolder(tree, primaryStoragePath)?.let { folder -> mountedRoots.any { root -> "$folder/".startsWith(root) } }

/**
 * Whether the folder or file [lookup] didn't find has been moved or deleted, given whether its volume is [mounted]
 * ([isVolumeMounted]). Off any volume, such as in the cloud, no answer is what an offline provider gives too.
 */
inline fun isDeleted(
    lookup: SafDirectoryHelper.DocumentLookup,
    mounted: Boolean?,
    existsAtPath: () -> Boolean
): Boolean = when (lookup) {
    SafDirectoryHelper.DocumentLookup.Missing -> mounted != false && !existsAtPath()
    SafDirectoryHelper.DocumentLookup.Unconfirmed -> mounted == true && !existsAtPath()
    else -> false
}

/** The folder of [tree] if it's on a volume MediaStore indexes, else null. */
internal fun indexedTreeFolder(
    tree: Uri,
    primaryStoragePath: String,
    mediaStoreVolumes: Set<String>
): String? = try {
    val treeDocumentId = DocumentsContract.getTreeDocumentId(tree)
    externalStorageTreeFolder(tree.authority, treeDocumentId, primaryStoragePath)
        ?.takeIf { mediaStoreIndexesTree(treeDocumentId, mediaStoreVolumes) }
} catch (e: IllegalArgumentException) {
    null
}

/** The volumes MediaStore indexes besides shared storage, by name; before Android 10 it can't say, so none. */
internal fun mediaStoreVolumes(context: Context): Set<String> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) MediaStore.getExternalVolumeNames(context) else emptySet()

@Suppress("DEPRECATION")
internal fun primaryStoragePath(): String = Environment.getExternalStorageDirectory().path
