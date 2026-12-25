package com.simplecityapps.imageloading.coil.source

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.net.toUri
import com.simplecityapps.imageloading.coil.ArtworkSource
import com.simplecityapps.imageloading.coil.FolderCoverMemo
import com.simplecityapps.mediaprovider.repository.songs.SongRepository
import com.simplecityapps.shuttle.model.Album
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.Song
import com.simplecityapps.shuttle.model.mediaStoreId
import com.simplecityapps.shuttle.storage.documentIdForPath
import com.simplecityapps.shuttle.storage.externalStorageTreeFolder
import java.io.InputStream

/** A folder tree the user has granted read access to: its URI, provider and root document id. */
internal data class GrantedTree(
    val uri: String,
    val authority: String?,
    val documentId: String
)

internal data class TreeDocument(
    val documentId: String,
    val name: String,
    val mimeType: String?,
    val size: Long
)

/** The persisted folder grants, and the documents reachable through them. */
internal interface DocumentTrees {
    fun grantedTrees(): List<GrantedTree>

    fun children(
        tree: GrantedTree,
        folderDocumentId: String
    ): List<TreeDocument>

    fun open(
        tree: GrantedTree,
        documentId: String
    ): InputStream?
}

/**
 * The cover image in a MediaStore song's folder, read through a folder grant that covers it. Only trees from the external
 * storage provider have a path to match the song's against.
 */
internal class GrantedFolderCovers(
    private val trees: DocumentTrees,
    private val primaryStoragePath: String,
    private val memo: FolderCoverMemo
) {
    private data class Grant(
        val tree: GrantedTree,
        val path: String
    )

    // Read when a request is checked and reused when it opens, so each request asks the system for its grants once
    @Volatile
    private var grants: List<Grant>? = null

    fun hasGrants(): Boolean = readGrants().isNotEmpty()

    fun covers(song: Song): Boolean = song.mediaStoreId() != null && folderOf(song, readGrants()) != null

    fun open(song: Song): InputStream? {
        val (tree, folderDocumentId) = folderOf(song, grants ?: readGrants()) ?: return null
        return memo.getOrFind(folderDocumentId) { findCover(tree, folderDocumentId) }
            ?.let { documentId -> trees.open(tree, documentId) }
    }

    private fun findCover(
        tree: GrantedTree,
        folderDocumentId: String
    ): String? = trees.children(tree, folderDocumentId)
        .filter { document -> isUsableImage(document.mimeType, document.size) && matchesFolderCoverName(document.name) }
        .maxByOrNull { document -> document.size }
        ?.documentId

    private fun readGrants(): List<Grant> = trees.grantedTrees()
        .mapNotNull { tree -> externalStorageTreeFolder(tree.authority, tree.documentId, primaryStoragePath)?.let { path -> Grant(tree, path) } }
        .also {
            if (it != grants) memo.clear()
            grants = it
        }

    /** The first granted tree holding the song's folder, and that folder's document id. */
    private fun folderOf(
        song: Song,
        grants: List<Grant>
    ): Pair<GrantedTree, String>? {
        return grants.firstNotNullOfOrNull { (tree, treePath) ->
            val documentId = documentIdForPath(song.path, tree.documentId, treePath) ?: return@firstNotNullOfOrNull null
            // A file at a volume's root has no '/' in its document id
            tree to documentId.substringBeforeLast('/', missingDelimiterValue = documentId.substringBefore(':') + ":")
        }
    }
}

internal class GrantedFolderSongArtworkSource(
    private val covers: GrantedFolderCovers
) : ArtworkSource.Local<Song> {
    override fun handles(model: Song): Boolean = covers.covers(model)

    override suspend fun open(model: Song): InputStream? = covers.open(model)
}

/** The cover beside the album's first MediaStore song. */
internal class GrantedFolderAlbumArtworkSource(
    private val covers: GrantedFolderCovers,
    private val songRepository: SongRepository
) : ArtworkSource.Local<Album> {
    // The album's folder is only known once its songs are read, so this can't check that a grant covers it
    override fun handles(model: Album): Boolean = MediaProviderType.MediaStore in model.mediaProviders && covers.hasGrants()

    override suspend fun open(model: Album): InputStream? = songRepository.songsOf(model)
        .firstOrNull { song -> song.mediaStoreId() != null }
        ?.let(covers::open)
}

internal class ContentResolverDocumentTrees(private val contentResolver: ContentResolver) : DocumentTrees {
    override fun grantedTrees(): List<GrantedTree> = contentResolver.persistedUriPermissions
        .filter { permission -> permission.isReadPermission && DocumentsContract.isTreeUri(permission.uri) }
        .map { permission -> GrantedTree(permission.uri.toString(), permission.uri.authority, DocumentsContract.getTreeDocumentId(permission.uri)) }

    override fun children(
        tree: GrantedTree,
        folderDocumentId: String
    ): List<TreeDocument> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree.uri.toUri(), folderDocumentId)
        val columns = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE
        )
        return contentResolver.query(uri, columns, null, null, null)?.use { cursor ->
            buildList {
                while (cursor.moveToNext()) {
                    add(TreeDocument(cursor.getString(0), cursor.getString(1).orEmpty(), cursor.getString(2), cursor.getLong(3)))
                }
            }
        }.orEmpty()
    }

    override fun open(
        tree: GrantedTree,
        documentId: String
    ): InputStream? {
        val uri: Uri = DocumentsContract.buildDocumentUriUsingTree(tree.uri.toUri(), documentId)
        return contentResolver.openInputStream(uri)
    }
}
