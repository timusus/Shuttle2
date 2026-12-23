package com.simplecityapps.imageloading.coil.source

import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.Song
import io.kotest.matchers.shouldBe
import java.io.InputStream
import kotlinx.coroutines.test.runTest
import org.junit.Test

class GrantedFolderArtworkSourceTest {
    private val music = GrantedTree(uri = "tree-music", authority = "com.android.externalstorage.documents", documentId = "primary:Music")

    private val trees = FakeDocumentTrees(listOf(music))

    private val covers = GrantedFolderCovers(trees, primaryStoragePath = "/storage/emulated/0")

    private val source = GrantedFolderSongArtworkSource(covers)

    private val song = song("/storage/emulated/0/Music/Album/song.mp3")

    @Test
    fun `a cover in a folder inside a granted tree is that song's art`() = runTest {
        trees.folders["primary:Music/Album"] = listOf(
            image("primary:Music/Album/back.jpg", "back.jpg", size = 9000),
            image("primary:Music/Album/cover.jpg", "cover.jpg"),
            image("primary:Music/Album/folder.png", "folder.png", size = 500)
        )

        source.handles(song) shouldBe true
        source.open(song)?.readText() shouldBe "primary:Music/Album/cover.jpg"
    }

    @Test
    fun `an album's art is the cover beside its first MediaStore song`() = runTest {
        trees.folders["primary:Music/Album"] = listOf(image("primary:Music/Album/cover.jpg", "cover.jpg"))
        val songs = listOf(song("remote", MediaProviderType.Jellyfin), song)

        val albumSource = GrantedFolderAlbumArtworkSource(covers, FakeSongRepository(songs))

        albumSource.open(createAlbum())?.readText() shouldBe "primary:Music/Album/cover.jpg"
    }

    @Test
    fun `a song outside every granted tree is not handled`() {
        source.handles(song("/storage/emulated/0/Download/song.mp3")) shouldBe false
    }

    @Test
    fun `a song on another volume than the grant is not handled`() {
        source.handles(song("/storage/1234-ABCD/Music/Album/song.mp3")) shouldBe false
    }

    @Test
    fun `a grant does not serve a folder whose name it only starts`() {
        val rock = music.copy(documentId = "primary:Music/Rock")
        val rockSource = GrantedFolderSongArtworkSource(GrantedFolderCovers(FakeDocumentTrees(listOf(rock)), primaryStoragePath = "/storage/emulated/0"))

        rockSource.handles(song("/storage/emulated/0/Music/Rock2/song.mp3")) shouldBe false
    }

    @Test
    fun `an album is not handled when no grant is for external storage`() {
        val downloads = GrantedTree(uri = "tree-downloads", authority = "com.android.providers.downloads.documents", documentId = "downloads")
        val covers = GrantedFolderCovers(FakeDocumentTrees(listOf(downloads)), primaryStoragePath = "/storage/emulated/0")

        GrantedFolderAlbumArtworkSource(covers, FakeSongRepository(listOf(song))).handles(createAlbum()) shouldBe false
    }

    @Test
    fun `a granted folder without a cover has no art, so the next source is tried`() = runTest {
        trees.folders["primary:Music/Album"] = listOf(image("primary:Music/Album/back.jpg", "back.jpg"))

        source.open(song) shouldBe null
    }

    private fun song(
        path: String,
        mediaProvider: MediaProviderType = MediaProviderType.MediaStore
    ): Song = createSong(mediaProvider, externalId = "7", path = path)

    private fun image(
        documentId: String,
        name: String,
        size: Long = 5000
    ) = TreeDocument(documentId, name, "image/jpeg", size)

    private fun InputStream.readText(): String = reader().readText()
}

/** Each document's content is its id. */
private class FakeDocumentTrees(private val grants: List<GrantedTree>) : DocumentTrees {
    val folders = mutableMapOf<String, List<TreeDocument>>()

    override fun grantedTrees() = grants

    override fun children(
        tree: GrantedTree,
        folderDocumentId: String
    ) = folders[folderDocumentId].orEmpty()

    override fun open(
        tree: GrantedTree,
        documentId: String
    ): InputStream = documentId.byteInputStream()
}
