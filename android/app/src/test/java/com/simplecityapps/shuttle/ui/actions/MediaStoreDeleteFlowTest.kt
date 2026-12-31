package com.simplecityapps.shuttle.ui.actions

import android.content.IntentSender
import android.net.Uri
import com.simplecityapps.createSong
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.model.Song
import io.kotest.matchers.shouldBe
import io.mockk.mockk
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Test

class MediaStoreDeleteFlowTest {

    private val confirmations = ConfirmationHandoff<IntentSender>()
    private val uris = (1L..2001L).associateWith { mockk<Uri>(relaxed = true) }
    private val edge = FakeEdge()
    private val songs = (1L..3L).map { scanned(it) }

    private class FakeEdge : MediaStoreDeleteEdge {
        val directResults = mutableMapOf<Uri, ArrayDeque<DirectDelete>>()
        val directCalls = mutableListOf<Uri>()
        val requests = mutableListOf<List<Uri>>()
        val rows = mutableMapOf<String, List<Uri>>()
        val files = mutableSetOf<String>()
        val undeletable = mutableSetOf<String>()

        /** Paths on a volume that's ejected as soon as something is deleted from it. */
        val ejected = mutableSetOf<String>()
        private val unmounted = mutableSetOf<String>()
        val calls = mutableListOf<String>()
        var writeAccess = true

        private fun pathOf(uri: Uri) = rows.entries.first { entry -> entry.value.any { it === uri } }.key

        private fun remove(path: String) {
            if (path in ejected) {
                unmounted += path
                files -= path
            }
            if (path !in undeletable) files -= path
        }

        /** What the system does when the user accepts the last request. */
        fun acceptRequest() = requests.last().forEach { remove(pathOf(it)) }

        override suspend fun urisAt(path: String) = rows[path].orEmpty()

        override suspend fun fileExists(path: String) = path in files

        override suspend fun isMounted(path: String) = path !in unmounted

        override suspend fun deleteFile(path: String): Boolean {
            calls += "file $path"
            val existed = path in files
            remove(path)
            return existed && path !in files
        }

        override fun createDeleteRequest(uris: List<Uri>): IntentSender {
            requests += uris
            return mockk()
        }

        override fun hasWriteAccess() = writeAccess

        override suspend fun deleteDirect(uri: Uri): DirectDelete {
            directCalls += uri
            calls += "row ${pathOf(uri)}"
            val result = directResults[uri]?.removeFirstOrNull() ?: DirectDelete.Failed
            if (result == DirectDelete.Deleted) remove(pathOf(uri))
            return result
        }
    }

    private fun CoroutineScope.hostAnswering(vararg answers: Boolean) = launch {
        for (answer in answers) {
            val request = confirmations.requests.first()
            confirmations.launch(request)
            if (answer && edge.requests.isNotEmpty()) edge.acceptRequest()
            confirmations.deliver(request.token, answer)
        }
    }

    private fun flow(sdkInt: Int) = MediaStoreDeleteFlow(edge, sdkInt, confirmations)

    private suspend fun MediaStoreDeleteFlow.deletion(vararg songs: Song) = delete(songs.toList(), callerActive = { true })

    private suspend fun MediaStoreDeleteFlow.delete(songs: List<Song>) = delete(songs, callerActive = { true }).deleted

    private fun path(id: Long) = "/storage/emulated/0/Music/$id.mp3"

    /** A Media Store source song whose file and single row are both there. */
    private fun scanned(id: Long, rows: List<Uri> = listOf(uris.getValue(id))): Song {
        edge.rows[path(id)] = rows
        edge.files += path(id)
        return createSong(id = id, path = path(id)).copy(mediaProvider = MediaProviderType.MediaStore, externalId = id.toString())
    }

    private fun script(song: Song, vararg results: DirectDelete) {
        edge.directResults[uris.getValue(song.id)] = ArrayDeque(results.toList())
    }

    @Test
    fun `api 30 asks once for the whole batch`() = runTest {
        hostAnswering(true)

        flow(30).delete(songs) shouldBe songs.toSet()

        edge.requests.size shouldBe 1
    }

    @Test
    fun `api 30 deletes nothing when the batch is declined`() = runTest {
        hostAnswering(false)

        flow(30).delete(songs) shouldBe emptySet()
    }

    @Test
    fun `api 29 stops at the first declined prompt and keeps earlier deletes`() = runTest {
        script(songs[0], DirectDelete.Deleted)
        script(songs[1], DirectDelete.NeedsConfirmation(mockk()))
        script(songs[2], DirectDelete.NeedsConfirmation(mockk()))
        hostAnswering(false)

        flow(29).delete(songs) shouldBe setOf(songs[0])

        edge.directCalls.size shouldBe 2
    }

    @Test
    fun `api 29 carries on after a failed delete`() = runTest {
        script(songs[0], DirectDelete.Failed)
        script(songs[1], DirectDelete.Deleted)
        script(songs[2], DirectDelete.Deleted)

        flow(29).delete(songs) shouldBe setOf(songs[1], songs[2])
    }

    @Test
    fun `api 29 retries a song after its prompt is accepted`() = runTest {
        script(songs[0], DirectDelete.NeedsConfirmation(mockk()), DirectDelete.Deleted)
        script(songs[1], DirectDelete.Failed)
        script(songs[2], DirectDelete.Deleted)
        hostAnswering(true)

        flow(29).delete(songs) shouldBe setOf(songs[0], songs[2])
    }

    @Test
    fun `a stored id that now belongs to another file is never requested`() = runTest {
        val song = scanned(1).copy(externalId = "2")
        hostAnswering(true)

        flow(30).deletion(song) shouldBe MediaStoreDeletion(setOf(song))

        edge.requests shouldBe listOf(listOf(uris.getValue(1)))
    }

    @Test
    fun `a file path with no row or two rows fails, and the rest of the batch goes in one request`() = runTest {
        val none = scanned(1, rows = emptyList())
        val two = scanned(2, rows = listOf(uris.getValue(2), uris.getValue(4)))
        val one = scanned(3)
        hostAnswering(true)

        flow(30).deletion(none, two, one) shouldBe MediaStoreDeletion(setOf(one))

        edge.requests shouldBe listOf(listOf(uris.getValue(3)))
    }

    @Test
    fun `a file missing beforehand fails`() = runTest {
        val missing = scanned(1)
        val there = scanned(2)
        edge.files -= missing.path
        hostAnswering(true)

        flow(30).deletion(missing, there) shouldBe MediaStoreDeletion(setOf(there))

        edge.requests shouldBe listOf(listOf(uris.getValue(2)))
    }

    @Test
    fun `a file on a volume unmounted after accepting isn't reported deleted`() = runTest {
        val onCard = scanned(1)
        edge.ejected += onCard.path
        hostAnswering(true)

        flow(30).deletion(onCard) shouldBe MediaStoreDeletion(emptySet())
    }

    @Test
    fun `api 29 doesn't report a file on an unmounted volume deleted`() = runTest {
        val onCard = scanned(1)
        edge.ejected += onCard.path
        script(onCard, DirectDelete.Deleted)

        flow(29).deletion(onCard) shouldBe MediaStoreDeletion(emptySet())
    }

    @Test
    fun `a file still there after an accepted request isn't reported deleted`() = runTest {
        val kept = scanned(1)
        val gone = scanned(2)
        edge.undeletable += kept.path
        hostAnswering(true)

        flow(30).deletion(kept, gone) shouldBe MediaStoreDeletion(setOf(gone))
    }

    @Test
    fun `a declined request is told apart from a failure`() = runTest {
        val song = scanned(1)
        hostAnswering(false)

        flow(30).deletion(song) shouldBe MediaStoreDeletion(emptySet(), declined = setOf(song))
    }

    @Test
    fun `a dialog no screen shows is a failure, not a decline`() = runTest {
        flow(30).deletion(scanned(1)) shouldBe MediaStoreDeletion(emptySet())
    }

    @Test
    fun `api 28 without write access fails every song`() = runTest {
        edge.writeAccess = false

        flow(28).deletion(scanned(1)) shouldBe MediaStoreDeletion(emptySet())

        edge.calls shouldBe emptyList()
    }

    @Test
    fun `api 28 deletes the file and then the row`() = runTest {
        val song = scanned(1)
        script(song, DirectDelete.Deleted)

        flow(28).deletion(song) shouldBe MediaStoreDeletion(setOf(song))

        edge.calls shouldBe listOf("file ${song.path}", "row ${song.path}")
    }

    @Test
    fun `api 28 keeps the row when the file won't go`() = runTest {
        val song = scanned(1)
        edge.undeletable += song.path
        script(song, DirectDelete.Deleted)

        flow(28).deletion(song) shouldBe MediaStoreDeletion(emptySet())

        edge.directCalls shouldBe emptyList()
    }

    @Test
    fun `api 30 sends 2001 songs in two requests and a decline keeps the first`() = runTest {
        val many = (1L..2001L).map { scanned(it) }
        hostAnswering(true, false)

        val result = flow(30).delete(many, callerActive = { true })

        edge.requests.map { it.size } shouldBe listOf(2000, 1)
        result shouldBe MediaStoreDeletion(many.take(2000).toSet(), declined = setOf(many.last()))
    }

    @Test
    fun `api 30 doesn't ask for later chunks after an unanswered one`() = runTest {
        val many = (1L..2001L).map { scanned(it) }

        flow(30).delete(many, callerActive = { true }) shouldBe MediaStoreDeletion(emptySet())

        edge.requests.size shouldBe 1
    }

    @Test
    fun `api 30 declines the chunks left once the screen is gone`() = runTest {
        val many = (1L..2001L).map { scanned(it) }
        hostAnswering(true)

        val result = flow(30).delete(many, callerActive = { edge.requests.isEmpty() })

        edge.requests.map { it.size } shouldBe listOf(2000)
        result shouldBe MediaStoreDeletion(many.take(2000).toSet(), declined = setOf(many.last()))
    }

    private fun twins(): List<Song> {
        val song = scanned(1)
        return listOf(song, song.copy(id = 9, mediaProvider = MediaProviderType.Shuttle, externalId = null))
    }

    @Test
    fun `api 28 gives two songs of one file the same outcome`() = runTest {
        val twins = twins()
        script(twins[0], DirectDelete.Deleted)

        flow(28).delete(twins) shouldBe twins.toSet()

        edge.directCalls.size shouldBe 1
    }

    @Test
    fun `api 29 gives two songs of one file the same outcome`() = runTest {
        val twins = twins()
        script(twins[0], DirectDelete.Deleted)

        flow(29).delete(twins) shouldBe twins.toSet()

        edge.directCalls.size shouldBe 1
    }

    @Test
    fun `api 30 requests a file two songs share once`() = runTest {
        val twins = twins()
        hostAnswering(true)

        flow(30).delete(twins) shouldBe twins.toSet()

        edge.requests shouldBe listOf(listOf(uris.getValue(1)))
    }
}
