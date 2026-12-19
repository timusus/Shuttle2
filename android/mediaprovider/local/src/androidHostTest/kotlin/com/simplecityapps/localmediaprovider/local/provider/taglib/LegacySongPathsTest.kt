package com.simplecityapps.localmediaprovider.local.provider.taglib

import android.net.Uri
import android.provider.DocumentsContract
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.Song
import io.kotest.matchers.shouldBe
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

private const val AUTHORITY = "com.android.externalstorage.documents"
private const val PRIMARY = "/storage/emulated/0"

@RunWith(RobolectricTestRunner::class)
class LegacySongPathsTest {
    private fun tree(documentId: String): Uri = DocumentsContract.buildTreeDocumentUri(AUTHORITY, documentId)

    private fun document(
        treeId: String,
        documentId: String
    ): String = DocumentsContract.buildDocumentUriUsingTree(tree(treeId), documentId).toString()

    private fun song(path: String) = Song(
        id = path.hashCode().toLong(), name = null, albumArtist = null, artists = emptyList(), album = null, track = null, disc = null, duration = 0, date = null,
        genres = emptyList(), path = path, size = 0, mimeType = "audio/mpeg", lastModified = null, lastPlayed = null, lastCompleted = null, playCount = 0,
        playbackPosition = 0, blacklisted = false, mediaProvider = MediaProviderType.Shuttle, lyrics = null, grouping = null, bitRate = null, bitDepth = null,
        sampleRate = null, channelCount = null
    )

    private fun legacy(
        songPath: String,
        folders: ScannerFolders
    ): Set<String> = legacySongPaths(listOf(song(songPath)), folders, PRIMARY)

    @Test
    fun `a file path or a document under a current tree is not legacy`() {
        val folders = ScannerFolders(includeTrees = listOf(tree("primary:Music")))
        legacySongPaths(listOf(song("$PRIMARY/Music/a.mp3"), song(document("primary:Music", "primary:Music/a.mp3"))), folders, PRIMARY) shouldBe emptySet()
    }

    @Test
    fun `a document under no current tree is legacy, and stays legacy under another folder's exclusion`() {
        val path = document("primary:", "primary:Music/a.mp3")
        val folders = ScannerFolders(filter = FolderFilter(excludes = listOf("$PRIMARY/Podcasts")), includeTrees = listOf(tree("primary:Music2")))
        legacy(path, folders) shouldBe setOf(path)
    }

    @Test
    fun `re-granting the tree a legacy song names makes it an ordinary song`() {
        val path = document("primary:", "primary:Music/a.mp3")
        legacy(path, ScannerFolders(includeTrees = listOf(tree("primary:")))) shouldBe emptySet()
    }

    @Test
    fun `a legacy song is held after its grant is revoked, until its folder is removed`() {
        val path = document("primary:Music", "primary:Music/a.mp3")
        legacy(path, ScannerFolders()) shouldBe setOf(path)
        legacy(path, ScannerFolders(removedTrees = listOf(tree("primary:Music")))) shouldBe emptySet()
    }

    @Test
    fun `removing a tree keeps a legacy song under a nested include, unless that is excluded`() {
        val path = document("primary:Music", "primary:Music/Rock/a.mp3")
        val removed = listOf(tree("primary:Music"))
        val rock = listOf(tree("primary:Music/Rock"))
        legacy(path, ScannerFolders(includeTrees = rock, removedTrees = removed)) shouldBe setOf(path)
        legacy(path, ScannerFolders(filter = FolderFilter(excludes = listOf("$PRIMARY/Music/Rock")), includeTrees = rock, removedTrees = removed)) shouldBe emptySet()
    }

    @Test
    fun `a song outside every current tree goes with its removed tree`() {
        val path = document("primary:Music", "primary:Music/Jazz/a.mp3")
        val folders = ScannerFolders(includeTrees = listOf(tree("primary:Music/Rock")), removedTrees = listOf(tree("primary:Music")))
        legacy(path, folders) shouldBe emptySet()
    }

    @Test
    fun `an exclusion removes a legacy song by its file path`() {
        val path = document("primary:", "primary:Music/Album/a.mp3")
        legacy(path, ScannerFolders(filter = FolderFilter(excludes = listOf("$PRIMARY/Music/Album")))) shouldBe emptySet()
    }

    @Test
    fun `removal is keyed by tree, so another volume's tree of the same path is kept`() {
        val sdCard = document("1234-5678:Music", "1234-5678:Music/a.mp3")
        val primary = document("primary:Music", "primary:Music/a.mp3")
        val removed = ScannerFolders(removedTrees = listOf(tree("primary:Music")))
        legacySongPaths(listOf(song(sdCard), song(primary)), removed, PRIMARY) shouldBe setOf(sdCard)
    }

    @Test
    fun `a document with no file path is held even under an exclusion`() {
        val path = "content://com.example.cloud.documents/tree/abc/document/xyz"
        legacy(path, ScannerFolders(filter = FolderFilter(excludes = listOf("$PRIMARY/Music")))) shouldBe setOf(path)
    }
}
