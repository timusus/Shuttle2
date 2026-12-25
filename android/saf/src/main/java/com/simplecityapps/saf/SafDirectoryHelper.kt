package com.simplecityapps.saf

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract
import java.io.FileNotFoundException
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import timber.log.Timber

/** Lists documents under SAF tree grants; every content resolver query runs on [ioDispatcher]. */
class SafDirectoryHelper(
    private val ioDispatcher: CoroutineDispatcher
) {
    /**
     * Traverses the contents of [rootUri], building a [DocumentNodeTree] (Trie) representing the directory structure.
     *
     * Leaves are represented by [FileNode], and only those whose mime type starts with 'audio' are included.
     *
     * Ends with [TreeStatus.Complete], or [TreeStatus.Unavailable] if any folder of the tree can't be listed (its access
     * was revoked, its volume isn't mounted): a partial tree would look like one whose files were deleted.
     *
     * A folder [skipFolder] returns true for is left out of the tree, and its contents aren't queried.
     *
     * This task is resource intensive. Should be called from a background thread.
     */
    fun buildFolderNodeTree(
        contentResolver: ContentResolver,
        rootUri: Uri,
        skipFolder: (DocumentNodeTree) -> Boolean = { false }
    ): Flow<TreeStatus> = flow {
        val tree =
            try {
                val docUri = DocumentsContract.buildDocumentUriUsingTree(rootUri, DocumentsContract.getTreeDocumentId(rootUri))
                val rootDocumentNode = retrieveDocumentNodes(contentResolver, docUri, rootUri).firstOrNull() ?: throw FileNotFoundException("No root document")
                DocumentNodeTree(docUri, rootUri, rootDocumentNode.documentId, rootDocumentNode.displayName, rootDocumentNode.mimeType).also { tree ->
                    traverseDocumentNodes(tree, contentResolver, rootUri, skipFolder)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The documents provider is another app, so anything it throws means the tree can't be read
                logUnlisted(e)
                emit(TreeStatus.Unavailable(rootUri, accessLost = e is SecurityException))
                return@flow
            }
        emit(TreeStatus.Complete(tree))
    }.flowOn(ioDispatcher)

    /** A missing folder is expected, so it isn't reported as an error; its exception names the folder, so it isn't logged. */
    private fun logUnlisted(e: Exception) {
        if (e is FileNotFoundException) {
            Timber.w("A folder couldn't be listed: its documents provider returned nothing")
        } else {
            Timber.e(e, "Failed to list a folder")
        }
    }

    /**
     * The contents of [folder], a folder of the tree at [rootUri] that [buildFolderNodeTree] skipped, as a tree of its own.
     * Null if it can't be listed.
     */
    suspend fun walkFolder(
        contentResolver: ContentResolver,
        rootUri: Uri,
        folder: DocumentNodeTree
    ): DocumentNodeTree? = try {
        folder.also { traverseDocumentNodes(it, contentResolver, rootUri) { false } }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        logUnlisted(e)
        null
    }

    /**
     * The document at [documentUri] (a file's, under a tree this app holds a grant to) as of now: [DocumentLookup.Found] with
     * its listing, [DocumentLookup.Missing] if the documents provider says there's no such document,
     * [DocumentLookup.Unconfirmed] if it gave no answer, which a provider may do for a gone file or while offline,
     * [DocumentLookup.Unreadable] if this app has lost access to the tree (the grant was revoked), or [DocumentLookup.Unknown]
     * if the provider failed, which says nothing either way.
     *
     * Costs one query, so it suits checking a few files rather than listing a folder.
     */
    suspend fun findDocument(
        contentResolver: ContentResolver,
        documentUri: Uri
    ): DocumentLookup = withContext(ioDispatcher) {
        try {
            // ContentResolver answers a provider it can't reach with no cursor too, which would read as a missing document
            val client = contentResolver.acquireUnstableContentProviderClient(documentUri) ?: return@withContext DocumentLookup.Unknown
            client.use { it.query(documentUri, DOCUMENT_PROJECTION, null, null, null) }.use { cursor ->
                if (cursor == null) {
                    DocumentLookup.Unconfirmed
                } else if (!cursor.moveToFirst()) {
                    DocumentLookup.Missing
                } else {
                    DocumentLookup.Found(
                        DocumentNode(
                            uri = documentUri,
                            documentId = cursor.getString(0),
                            displayName = cursor.getString(1),
                            mimeType = cursor.getString(2) ?: "",
                            lastModified = cursor.getLong(3),
                            size = cursor.getLong(4)
                        )
                    )
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IllegalArgumentException) {
            // The external storage provider checks a document is under the tree before looking it up, and that check
            // throws this for one whose file is gone. Not logged: a deleted folder has one per song
            DocumentLookup.Unconfirmed
        } catch (e: SecurityException) {
            Timber.w(e, "No access to $documentUri")
            DocumentLookup.Unreadable
        } catch (e: Exception) {
            Timber.e(e, "Failed to look up $documentUri")
            DocumentLookup.Unknown
        }
    }

    sealed interface DocumentLookup {
        data class Found(val node: DocumentNode) : DocumentLookup

        data object Missing : DocumentLookup

        data object Unconfirmed : DocumentLookup

        data object Unreadable : DocumentLookup

        data object Unknown : DocumentLookup
    }

    private suspend fun traverseDocumentNodes(
        parent: DocumentNodeTree,
        contentResolver: ContentResolver,
        rootUri: Uri,
        skipFolder: (DocumentNodeTree) -> Boolean
    ) {
        val documentNodes = retrieveDocumentNodes(contentResolver, DocumentsContract.buildChildDocumentsUriUsingTree(rootUri, parent.documentId), rootUri)
        for (documentNode in documentNodes) {
            when (documentNode) {
                is DocumentNodeTree -> if (!skipFolder(documentNode)) traverseDocumentNodes(parent.addTreeNode(documentNode), contentResolver, rootUri, skipFolder)

                else -> {
                    if (documentNode.mimeType.startsWith("audio")) {
                        // Add files with mimetype "audio/*"
                        parent.addLeafNode(documentNode)
                        continue
                    }

                    if (arrayOf("mp3", "3gp", "mp4", "m4a", "m4b", "aac", "ts", "flac", "mid", "xmf", "mxmf", "midi", "rtttl", "rtx", "ota", "imy", "ogg", "mkv", "wav", "opus", "m3u", "m3u8")
                            .contains(documentNode.ext)
                    ) {
                        // Add files with audio-related extensions
                        parent.addLeafNode(documentNode)
                        continue
                    }
                }
            }
        }
    }

    /**
     * Builds a list of [DocumentNode] from the passed in [Uri].
     *
     * This involves a content resolver query, and should be called from a background thread.
     *
     * @throws SecurityException without access to [uri]
     * @throws FileNotFoundException if the documents provider returns no cursor
     */
    private suspend fun retrieveDocumentNodes(
        contentResolver: ContentResolver,
        uri: Uri,
        rootUri: Uri
    ): List<DocumentNode> = withContext(ioDispatcher) {
        val documentNodes = mutableListOf<DocumentNode>()
        contentResolver.query(
            uri,
            DOCUMENT_PROJECTION,
            null,
            null,
            null
        ).use { cursor ->
            cursor?.let {
                while (cursor.moveToNext()) {
                    val mimeType = cursor.getString(2)
                    val documentId = cursor.getString(0)
                    if (mimeType == DocumentsContract.Document.MIME_TYPE_DIR) {
                        documentNodes.add(
                            DocumentNodeTree(
                                uri = DocumentsContract.buildDocumentUriUsingTree(uri, documentId),
                                rootUri = rootUri,
                                documentId = documentId,
                                displayName = cursor.getString(1),
                                mimeType = mimeType
                            )
                        )
                    } else {
                        documentNodes.add(
                            DocumentNode(
                                uri = DocumentsContract.buildDocumentUriUsingTree(uri, documentId),
                                documentId = documentId,
                                displayName = cursor.getString(1),
                                mimeType = mimeType,
                                lastModified = cursor.getLong(3),
                                size = cursor.getLong(4)
                            )
                        )
                    }
                }
            } ?: throw FileNotFoundException("No cursor for $uri")
        }
        documentNodes
    }

    private val DOCUMENT_PROJECTION =
        arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED,
            DocumentsContract.Document.COLUMN_SIZE
        )

    sealed interface TreeStatus {
        data class Complete(val tree: DocumentNodeTree) : TreeStatus

        /** Some or all of the tree at [rootUri] couldn't be read; [accessLost] if this app may no longer read it. */
        data class Unavailable(
            val rootUri: Uri,
            val accessLost: Boolean
        ) : TreeStatus
    }
}
