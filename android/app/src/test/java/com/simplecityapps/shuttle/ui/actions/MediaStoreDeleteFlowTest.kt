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

    private val songs = (1L..3L).map { createSong(id = it).copy(mediaProvider = MediaProviderType.MediaStore, externalId = it.toString()) }
    private val confirmations = ConfirmationHandoff<IntentSender>()
    private val uris = (1L..3L).associateWith { mockk<Uri>(relaxed = true) }

    private class FakeEdge(private val uris: Map<Long, Uri>) : MediaStoreDeleteEdge {
        val directResults = mutableMapOf<Uri, ArrayDeque<DirectDelete>>()
        val directCalls = mutableListOf<Uri>()
        var deleteRequests = 0

        val rows = mutableMapOf<String, List<Uri>>()
        val remainingFiles = mutableSetOf<String>()
        var requestedUris = emptyList<Uri>()
        var writeAccess = true

        override fun uriFor(externalId: Long) = uris.getValue(externalId)

        override suspend fun urisAt(path: String) = rows[path].orEmpty()

        override suspend fun fileExists(path: String) = path in remainingFiles

        override fun createDeleteRequest(uris: List<Uri>): IntentSender {
            deleteRequests++
            requestedUris = uris
            return mockk()
        }

        override fun hasWriteAccess() = writeAccess

        override suspend fun deleteDirect(uri: Uri): DirectDelete {
            directCalls += uri
            return directResults.getValue(uri).removeFirst()
        }
    }

    private val edge = FakeEdge(uris)

    private fun CoroutineScope.hostAnswering(vararg answers: Boolean) = launch {
        for (answer in answers) {
            val request = confirmations.requests.first()
            confirmations.launch(request)
            confirmations.deliver(request.token, answer)
        }
    }

    private fun flow(sdkInt: Int) = MediaStoreDeleteFlow(edge, sdkInt, confirmations)

    private suspend fun MediaStoreDeleteFlow.delete(songs: List<Song>) = delete(songs, callerActive = { true }).deleted

    private fun scanned(id: Long, rows: List<Uri> = listOf(uris.getValue(id))): Song {
        val path = "/storage/emulated/0/Music/$id.mp3"
        edge.rows[path] = rows
        return createSong(id = id, path = path)
    }

    private fun script(song: Song, vararg results: DirectDelete) {
        edge.directResults[uris.getValue(song.externalId!!.toLong())] = ArrayDeque(results.toList())
    }

    @Test
    fun `api 30 asks once for the whole batch`() = runTest {
        hostAnswering(true)

        flow(30).delete(songs) shouldBe songs.toSet()

        edge.deleteRequests shouldBe 1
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
    fun `a file path with no row or two rows fails, and the rest of the batch goes in one request`() = runTest {
        val none = scanned(1, rows = emptyList())
        val two = scanned(2, rows = listOf(uris.getValue(2), uris.getValue(3)))
        val one = scanned(3)
        hostAnswering(true)

        flow(30).delete(listOf(none, two, one), callerActive = { true }) shouldBe MediaStoreDeletion(setOf(one))

        edge.requestedUris shouldBe listOf(uris.getValue(3))
    }

    @Test
    fun `a file still there after an accepted request isn't reported deleted`() = runTest {
        val kept = scanned(1)
        val gone = scanned(2)
        edge.remainingFiles += kept.path
        hostAnswering(true)

        flow(30).delete(listOf(kept, gone), callerActive = { true }) shouldBe MediaStoreDeletion(setOf(gone))
    }

    @Test
    fun `a declined request is told apart from a failure`() = runTest {
        val song = scanned(1)
        hostAnswering(false)

        flow(30).delete(listOf(song), callerActive = { true }) shouldBe MediaStoreDeletion(emptySet(), declined = setOf(song))
    }

    @Test
    fun `a dialog no screen shows is a failure, not a decline`() = runTest {
        flow(30).delete(listOf(scanned(1)), callerActive = { true }) shouldBe MediaStoreDeletion(emptySet())
    }

    @Test
    fun `api 28 without write access fails every song`() = runTest {
        edge.writeAccess = false

        flow(28).delete(listOf(scanned(1)), callerActive = { true }) shouldBe MediaStoreDeletion(emptySet())

        edge.directCalls shouldBe emptyList()
    }

    @Test
    fun `api 28 reports a file the delete left behind as failed`() = runTest {
        val song = scanned(1)
        edge.remainingFiles += song.path
        edge.directResults[uris.getValue(1)] = ArrayDeque(listOf(DirectDelete.Deleted))

        flow(28).delete(listOf(song), callerActive = { true }) shouldBe MediaStoreDeletion(emptySet())
    }

    @Test
    fun `api 29 retries a song after its prompt is accepted`() = runTest {
        script(songs[0], DirectDelete.NeedsConfirmation(mockk()), DirectDelete.Deleted)
        script(songs[1], DirectDelete.Failed)
        script(songs[2], DirectDelete.Deleted)
        hostAnswering(true)

        flow(29).delete(songs) shouldBe setOf(songs[0], songs[2])
    }
}
