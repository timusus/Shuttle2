package com.simplecityapps.mediaprovider

import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import com.simplecityapps.shuttle.persistence.SourceStateStore
import io.kotest.matchers.shouldBe
import kotlin.test.Test
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class ServerPlaylistSyncTest {
    private val server = FakeServer()
    private val preferences = SourceStateStore(InMemoryKeyValueStore())
    private val source = MediaProviderType.Jellyfin.name

    private fun TestScope.sync() = ServerPlaylistSync(setOf(server), preferences, backgroundScope)

    @Test
    fun `edits are kept across a restart and sent in order - updating the songs the server holds`() = runTest {
        server.playlists["p1"] = server.playlist(A)
        preferences.setPlaylistServerSongs(source, mapOf("p1" to listOf(A)))
        server.offline = true
        sync().apply {
            enqueue(MediaProviderType.Jellyfin, PlaylistEdit.Add("p1", listOf(B)))
            enqueue(MediaProviderType.Jellyfin, PlaylistEdit.Remove("p1", listOf(A)))
            enqueue(MediaProviderType.Jellyfin, PlaylistEdit.Add("p1", listOf(C)))
        }
        runCurrent()

        server.offline = false
        val relaunched = sync()
        relaunched.pendingPlaylistIds(MediaProviderType.Jellyfin) shouldBe setOf("p1")
        relaunched.send(MediaProviderType.Jellyfin)

        server.calls shouldBe listOf("add [$B]", "remove [e0]", "add [$C]")
        server.songs("p1") shouldBe listOf(B, C)
        preferences.playlistServerSongs(source) shouldBe mapOf("p1" to listOf(B, C))
        relaunched.pendingPlaylistIds(MediaProviderType.Jellyfin) shouldBe emptySet()
    }

    @Test
    fun `an edit the server doesn't get stays queued - with those after it`() = runTest {
        server.playlists["p1"] = server.playlist(A)
        server.offline = true
        val sync = sync()

        sync.enqueue(MediaProviderType.Jellyfin, PlaylistEdit.Add("p1", listOf(B)))
        sync.enqueue(MediaProviderType.Jellyfin, PlaylistEdit.Add("p1", listOf(C)))
        runCurrent()

        server.songs("p1") shouldBe listOf(A)
        preferences.pendingPlaylistEdits(source)?.lines()?.size shouldBe 2

        server.offline = false
        sync.send(MediaProviderType.Jellyfin)
        server.songs("p1") shouldBe listOf(A, B, C)
    }

    @Test
    fun `an edit is sent as soon as it's queued`() = runTest {
        server.playlists["p1"] = server.playlist(A)

        sync().enqueue(MediaProviderType.Jellyfin, PlaylistEdit.Add("p1", listOf(B)))
        runCurrent()

        server.songs("p1") shouldBe listOf(A, B)
        preferences.pendingPlaylistEdits(source) shouldBe null
    }

    @Test
    fun `a playlist the server no longer has drops its edits - and only its`() = runTest {
        server.playlists["p2"] = server.playlist(A)
        server.offline = true
        val sync = sync()
        sync.enqueue(MediaProviderType.Jellyfin, PlaylistEdit.Add("gone", listOf(B)))
        sync.enqueue(MediaProviderType.Jellyfin, PlaylistEdit.Add("p2", listOf(B)))
        sync.enqueue(MediaProviderType.Jellyfin, PlaylistEdit.Remove("gone", listOf(A)))
        runCurrent()

        server.offline = false
        sync.send(MediaProviderType.Jellyfin)

        server.calls shouldBe listOf("add [$B]")
        server.songs("p2") shouldBe listOf(A, B)
        sync.pendingPlaylistIds(MediaProviderType.Jellyfin) shouldBe emptySet()
    }

    @Test
    fun `an edit the server refuses is dropped and the rest are sent`() = runTest {
        server.playlists["p1"] = server.playlist(A)
        server.refuse = true
        val sync = sync()
        sync.enqueue(MediaProviderType.Jellyfin, PlaylistEdit.Add("p1", listOf(B)))
        runCurrent()

        server.refuse = false
        sync.enqueue(MediaProviderType.Jellyfin, PlaylistEdit.Add("p1", listOf(C)))
        runCurrent()

        server.songs("p1") shouldBe listOf(A, C)
        sync.pendingPlaylistIds(MediaProviderType.Jellyfin) shouldBe emptySet()
    }

    @Test
    fun `a reorder moves the server's entries into the new order - leaving an entry S2 doesn't name where it is`() = runTest {
        server.playlists["p1"] = server.playlist(A, UNKNOWN, B, C)

        sync().enqueue(MediaProviderType.Jellyfin, PlaylistEdit.Reorder("p1", listOf(C, A, B)))
        runCurrent()

        server.songs("p1") shouldBe listOf(C, UNKNOWN, A, B)
    }

    @Test
    fun `a reorder matches a song's entries by occurrence and skips what's already in place`() = runTest {
        server.playlists["p1"] = server.playlist(A, B, A, C)

        sync().enqueue(MediaProviderType.Jellyfin, PlaylistEdit.Reorder("p1", listOf(A, A, B, C)))
        runCurrent()

        server.songs("p1") shouldBe listOf(A, A, B, C)
        server.calls shouldBe listOf("move e2 1")
    }

    @Test
    fun `removing one entry of a song leaves its other entries - removing every entry takes them all`() = runTest {
        server.playlists["p1"] = server.playlist(A, B, A)
        preferences.setPlaylistServerSongs(source, mapOf("p1" to listOf(A, B, A)))
        val sync = sync()

        sync.enqueue(MediaProviderType.Jellyfin, PlaylistEdit.Remove("p1", listOf(A)))
        runCurrent()
        server.songs("p1") shouldBe listOf(B, A)
        preferences.playlistServerSongs(source) shouldBe mapOf("p1" to listOf(B, A))

        server.playlists["p1"] = server.playlist(A, B, A)
        sync.enqueue(MediaProviderType.Jellyfin, PlaylistEdit.Remove("p1", listOf(A), everyEntry = true))
        runCurrent()
        server.songs("p1") shouldBe listOf(B)
    }

    @Test
    fun `removing the last copy of a song removes that copy`() = runTest {
        holding(A, B, A)

        sync().enqueue(MediaProviderType.Jellyfin, removal(listOf(A, B, A), 2))
        runCurrent()

        server.songs("p1") shouldBe listOf(A, B)
        preferences.playlistServerSongs(source) shouldBe mapOf("p1" to listOf(A, B))
    }

    @Test
    fun `removing the first copy of a song removes that copy`() = runTest {
        holding(A, B, A)

        sync().enqueue(MediaProviderType.Jellyfin, removal(listOf(A, B, A), 0))
        runCurrent()

        server.songs("p1") shouldBe listOf(B, A)
        preferences.playlistServerSongs(source) shouldBe mapOf("p1" to listOf(B, A))
    }

    @Test
    fun `removing both copies of a song at once removes both`() = runTest {
        holding(A, B, A)

        sync().enqueue(MediaProviderType.Jellyfin, removal(listOf(A, B, A), 0, 2))
        runCurrent()

        server.songs("p1") shouldBe listOf(B)
        preferences.playlistServerSongs(source) shouldBe mapOf("p1" to listOf(B))
    }

    @Test
    fun `removing the middle one of three copies leaves the outer two`() = runTest {
        holding(A, B, A, C, A)

        sync().enqueue(MediaProviderType.Jellyfin, removal(listOf(A, B, A, C, A), 2))
        runCurrent()

        server.songs("p1") shouldBe listOf(A, B, C, A)
        preferences.playlistServerSongs(source) shouldBe mapOf("p1" to listOf(A, B, C, A))
    }

    @Test
    fun `a removal resent after its answer is lost takes no other copy`() = runTest {
        for (position in listOf(0, 2)) {
            holding(A, B, A)
            server.lostAnswers = 1
            val sync = sync()

            sync.enqueue(MediaProviderType.Jellyfin, removal(listOf(A, B, A), position))
            runCurrent()
            val afterLostAnswer = server.songs("p1")
            sync.send(MediaProviderType.Jellyfin)

            server.songs("p1") shouldBe afterLostAnswer
            server.songs("p1").size shouldBe 2
            sync.pendingPlaylistIds(MediaProviderType.Jellyfin) shouldBe emptySet()
        }
    }

    @Test
    fun `copies of one song removed over more than one batch are the ones named`() = runTest {
        // A, then 100 other songs, then two more copies of A: the removal of all but the middle copy spans two batches
        val held = listOf(A) + MANY.take(100) + listOf(A, A)
        holding(*held.toTypedArray())
        server.faults[2] = PlaylistWriteResult.Failed
        val sync = sync()

        sync.enqueue(MediaProviderType.Jellyfin, removal(held, *(0..100).toList().toIntArray(), 102))
        runCurrent()
        sync.send(MediaProviderType.Jellyfin)

        server.playlists.getValue("p1").map { entry -> entry.entryId } shouldBe listOf("e101")
        preferences.playlistServerSongs(source) shouldBe mapOf("p1" to listOf(A))
    }

    @Test
    fun `a removal saved by an older version still takes the first copy`() = runTest {
        holding(A, B, A)
        preferences.setPendingPlaylistEdits(source, "remove\tp1\t$A")

        sync().send(MediaProviderType.Jellyfin)

        server.songs("p1") shouldBe listOf(B, A)
    }

    @Test
    fun `a removal keeps its copy across a restart`() = runTest {
        holding(A, B, A)
        server.offline = true
        sync().enqueue(MediaProviderType.Jellyfin, removal(listOf(A, B, A), 2))
        runCurrent()

        server.offline = false
        sync().send(MediaProviderType.Jellyfin)

        server.songs("p1") shouldBe listOf(A, B)
    }

    @Test
    fun `two removals queued offline one after the other each take their copy`() = runTest {
        holding(A, B, A, C, A)
        server.offline = true
        val sync = sync()
        sync.enqueue(MediaProviderType.Jellyfin, removal(listOf(A, B, A, C, A), 4))
        sync.enqueue(MediaProviderType.Jellyfin, removal(listOf(A, B, A, C), 2))
        runCurrent()

        server.offline = false
        sync.send(MediaProviderType.Jellyfin)

        server.songs("p1") shouldBe listOf(A, B, C)
        preferences.playlistServerSongs(source) shouldBe mapOf("p1" to listOf(A, B, C))
    }

    @Test
    fun `both copies of a song go when the server fails after removing one`() = runTest {
        holding(A, B, A)

        removeFailingAfterOne(removal(listOf(A, B, A), 0, 2))

        server.songs("p1") shouldBe listOf(B)
        preferences.playlistServerSongs(source) shouldBe mapOf("p1" to listOf(B))
    }

    @Test
    fun `two of three copies go when the server fails after removing one`() = runTest {
        holding(A, A, B, A)

        removeFailingAfterOne(removal(listOf(A, A, B, A), 0, 3))

        server.songs("p1") shouldBe listOf(A, B)
        preferences.playlistServerSongs(source) shouldBe mapOf("p1" to listOf(A, B))
    }

    @Test
    fun `removing both copies of a song the server holds once removes it`() = runTest {
        holding(A)

        sync().enqueue(MediaProviderType.Jellyfin, removal(listOf(A, A), 0, 1))
        runCurrent()

        server.songs("p1") shouldBe emptyList()
        preferences.playlistServerSongs(source) shouldBe mapOf("p1" to emptyList())
    }

    /** Sends [edit] to a server that fails once it has removed one entry, then sends it again. */
    private suspend fun TestScope.removeFailingAfterOne(edit: PlaylistEdit) {
        server.failAfterOneRemoval = true
        val sync = sync()
        sync.enqueue(MediaProviderType.Jellyfin, edit)
        runCurrent()
        sync.send(MediaProviderType.Jellyfin)
    }

    private fun holding(vararg paths: String) {
        server.playlists["p1"] = server.playlist(*paths)
        preferences.setPlaylistServerSongs(source, mapOf("p1" to paths.toList()))
    }

    private fun removal(
        before: List<String>,
        vararg positions: Int
    ) = PlaylistEdit.Remove.at("p1", before, positions.toList())

    @Test
    fun `an import runs once the queued edits are sent`() = runTest {
        server.playlists["p1"] = server.playlist(A)
        server.offline = true
        val sync = sync()
        sync.enqueue(MediaProviderType.Jellyfin, PlaylistEdit.Add("p1", listOf(B)))
        runCurrent()

        server.offline = false
        val seen = sync.withEditsSent(MediaProviderType.Jellyfin) { server.songs("p1") to sync.pendingPlaylistIds(MediaProviderType.Jellyfin) }

        seen shouldBe (listOf(A, B) to emptySet())
    }

    @Test
    fun `an edit to a server without a writer isn't queued`() = runTest {
        val sync = sync()
        sync.enqueue(MediaProviderType.Plex, PlaylistEdit.Add("p1", listOf(B)))

        sync.handles(MediaProviderType.Plex) shouldBe false
        sync.pendingPlaylistIds(MediaProviderType.Plex) shouldBe emptySet()
    }

    /** A server's playlists, as entries, edited as a Jellyfin server would edit them: a move puts the entry at its final index. */
    @Test
    fun `a rename is kept across a restart and sent - a name can't break the queue`() = runTest {
        server.playlists["p1"] = server.playlist(A)
        preferences.setPlaylistServerSongs(source, mapOf("p1" to listOf(A)))
        server.offline = true
        sync().enqueue(MediaProviderType.Jellyfin, PlaylistEdit.Rename("p1", "Road\ttrip\nmix"))
        runCurrent()

        server.offline = false
        val relaunched = sync()
        relaunched.pendingPlaylistIds(MediaProviderType.Jellyfin) shouldBe setOf("p1")
        relaunched.send(MediaProviderType.Jellyfin)

        server.names["p1"] shouldBe "Road trip mix"
        preferences.playlistServerSongs(source) shouldBe mapOf("p1" to listOf(A))
        relaunched.pendingPlaylistIds(MediaProviderType.Jellyfin) shouldBe emptySet()
    }

    @Test
    fun `deleting a playlist drops its queued edits and the songs it held on the server`() = runTest {
        server.playlists["p1"] = server.playlist(A)
        server.playlists["p2"] = server.playlist(A)
        preferences.setPlaylistServerSongs(source, mapOf("p1" to listOf(A), "p2" to listOf(A)))
        server.offline = true
        val sync = sync()
        sync.enqueue(MediaProviderType.Jellyfin, PlaylistEdit.Add("p1", listOf(B)))
        sync.enqueue(MediaProviderType.Jellyfin, PlaylistEdit.Add("p2", listOf(B)))
        sync.enqueue(MediaProviderType.Jellyfin, PlaylistEdit.Rename("p1", "Gone soon"))
        sync.enqueue(MediaProviderType.Jellyfin, PlaylistEdit.Delete("p1"))
        runCurrent()
        // Held back from the import until the server has deleted it, so the import can't bring it back
        sync.pendingPlaylistIds(MediaProviderType.Jellyfin) shouldBe setOf("p1", "p2")

        server.offline = false
        sync.send(MediaProviderType.Jellyfin)

        server.calls shouldBe listOf("add [$B]", "delete")
        server.playlists.keys shouldBe setOf("p2")
        preferences.playlistServerSongs(source) shouldBe mapOf("p2" to listOf(A, B))
        sync.pendingPlaylistIds(MediaProviderType.Jellyfin) shouldBe emptySet()
    }

    @Test
    fun `a delete the server refuses is dropped - the next import brings the playlist back`() = runTest {
        server.playlists["p1"] = server.playlist(A)
        preferences.setPlaylistServerSongs(source, mapOf("p1" to listOf(A)))
        server.refuse = true
        val sync = sync()

        sync.enqueue(MediaProviderType.Jellyfin, PlaylistEdit.Delete("p1"))
        runCurrent()

        server.playlists.keys shouldBe setOf("p1")
        preferences.playlistServerSongs(source) shouldBe mapOf("p1" to listOf(A))
        sync.pendingPlaylistIds(MediaProviderType.Jellyfin) shouldBe emptySet()
    }

    @Test
    fun `a large add that fails part-way sends only the unsent songs next time`() = runTest {
        server.playlists["p1"] = server.playlist()
        server.faults[2] = PlaylistWriteResult.Failed
        val sync = sync()

        sync.enqueue(MediaProviderType.Jellyfin, PlaylistEdit.Add("p1", MANY))
        runCurrent()
        server.songs("p1") shouldBe MANY.take(100)
        sync.pendingPlaylistIds(MediaProviderType.Jellyfin) shouldBe setOf("p1")

        sync().send(MediaProviderType.Jellyfin)

        server.songs("p1") shouldBe MANY
        preferences.playlistServerSongs(source) shouldBe mapOf("p1" to MANY)
        sync.pendingPlaylistIds(MediaProviderType.Jellyfin) shouldBe emptySet()
    }

    @Test
    fun `a large remove that fails part-way doesn't take a second copy of a song`() = runTest {
        val held = MANY + MANY.first()
        server.playlists["p1"] = server.playlist(*held.toTypedArray())
        preferences.setPlaylistServerSongs(source, mapOf("p1" to held))
        server.faults[2] = PlaylistWriteResult.Failed
        val sync = sync()

        sync.enqueue(MediaProviderType.Jellyfin, PlaylistEdit.Remove("p1", MANY))
        runCurrent()
        server.songs("p1") shouldBe held.drop(100)

        sync.send(MediaProviderType.Jellyfin)

        server.songs("p1") shouldBe listOf(MANY.first())
        preferences.playlistServerSongs(source) shouldBe mapOf("p1" to listOf(MANY.first()))
    }

    @Test
    fun `a batch the server refuses drops the rest - forgets the playlist's version and is published once`() = runTest {
        server.playlists["p1"] = server.playlist()
        preferences.setPlaylistVersions(source, mapOf("p1" to "1", "p2" to "1"))
        server.faults[2] = PlaylistWriteResult.Refused
        val sync = sync()
        val refusals = mutableListOf<MediaProviderType>()
        backgroundScope.launch { sync.refused.toList(refusals) }

        sync.enqueue(MediaProviderType.Jellyfin, PlaylistEdit.Add("p1", MANY))
        runCurrent()

        server.songs("p1") shouldBe MANY.take(100)
        server.calls.size shouldBe 1
        preferences.playlistServerSongs(source) shouldBe mapOf("p1" to MANY.take(100))
        preferences.playlistVersions(source) shouldBe mapOf("p2" to "1")
        sync.pendingPlaylistIds(MediaProviderType.Jellyfin) shouldBe emptySet()
        refusals shouldBe listOf(MediaProviderType.Jellyfin)
    }

    @Test
    fun `several refused edits to one playlist are published once`() = runTest {
        server.playlists["p1"] = server.playlist(A)
        server.offline = true
        val sync = sync()
        val refusals = mutableListOf<MediaProviderType>()
        sync.enqueue(MediaProviderType.Jellyfin, PlaylistEdit.Add("p1", listOf(B)))
        sync.enqueue(MediaProviderType.Jellyfin, PlaylistEdit.Add("p1", listOf(C)))
        runCurrent()

        server.offline = false
        server.refuse = true
        sync.send(MediaProviderType.Jellyfin)
        // Collected only now: a refusal from before anyone listened is still delivered
        backgroundScope.launch { sync.refused.toList(refusals) }
        runCurrent()

        refusals shouldBe listOf(MediaProviderType.Jellyfin)
    }

    @Test
    fun `refusals for two playlists are both delivered to a later listener`() = runTest {
        server.playlists["p1"] = server.playlist(A)
        server.playlists["p2"] = server.playlist(A)
        server.refuse = true
        val sync = sync()
        val refusals = mutableListOf<MediaProviderType>()
        sync.enqueue(MediaProviderType.Jellyfin, PlaylistEdit.Add("p1", listOf(B)))
        sync.enqueue(MediaProviderType.Jellyfin, PlaylistEdit.Add("p2", listOf(B)))
        runCurrent()

        backgroundScope.launch { sync.refused.toList(refusals) }
        runCurrent()

        refusals shouldBe listOf(MediaProviderType.Jellyfin, MediaProviderType.Jellyfin)
    }

    @Test
    fun `deleting a playlist while its add is being sent still deletes it - and keeps the other playlist's edit`() = runTest {
        server.playlists["p1"] = server.playlist(A)
        server.playlists["p2"] = server.playlist(A)
        val sync = sync()
        server.afterAdd = {
            server.afterAdd = {}
            sync.enqueue(MediaProviderType.Jellyfin, PlaylistEdit.Add("p2", listOf(C)))
            sync.enqueue(MediaProviderType.Jellyfin, PlaylistEdit.Delete("p1"))
        }

        sync.enqueue(MediaProviderType.Jellyfin, PlaylistEdit.Add("p1", listOf(B)))
        runCurrent()

        server.calls shouldBe listOf("add [$B]", "add [$C]", "delete")
        server.playlists.keys shouldBe setOf("p2")
        server.songs("p2") shouldBe listOf(A, C)
        sync.pendingPlaylistIds(MediaProviderType.Jellyfin) shouldBe emptySet()
    }

    private class FakeServer : ServerPlaylistWriter {
        override val type = MediaProviderType.Jellyfin
        val playlists = mutableMapOf<String, MutableList<ServerPlaylistEntry>>()
        val names = mutableMapOf<String, String>()
        val calls = mutableListOf<String>()
        var offline = false
        var refuse = false

        /** How many removes the server makes whose answer never arrives. */
        var lostAnswers = 0

        /** The next remove takes only its first entry, then fails, as on a server that removes one entry per request. */
        var failAfterOneRemoval = false
        private var nextEntry = 0

        /** The answer to the n-th add or remove, instead of doing it. */
        val faults = mutableMapOf<Int, PlaylistWriteResult<Nothing>>()
        private var writes = 0

        /** Runs once the server has made an add, before the answer to it arrives. */
        var afterAdd: suspend () -> Unit = {}

        fun playlist(vararg paths: String): MutableList<ServerPlaylistEntry> = paths.mapTo(mutableListOf()) { path -> ServerPlaylistEntry("e${nextEntry++}", path) }

        fun songs(playlistId: String): List<String> = playlists.getValue(playlistId).map { entry -> entry.songPath }

        override suspend fun entries(playlistId: String) = answer(playlistId) { entries -> entries.toList() }

        override suspend fun add(
            playlistId: String,
            songPaths: List<String>
        ): PlaylistWriteResult<Unit> {
            val result = faults[++writes] ?: answer(playlistId, "add $songPaths") { entries ->
                entries += playlist(*songPaths.toTypedArray())
                Unit
            }
            afterAdd()
            return result
        }

        override suspend fun remove(
            playlistId: String,
            entryIds: List<String>
        ): PlaylistWriteResult<Unit> {
            val made = if (failAfterOneRemoval) entryIds.take(1) else entryIds
            val result = faults[++writes] ?: answer(playlistId, "remove $made") { entries ->
                entries.removeAll { entry -> entry.entryId in made }
                Unit
            }
            val unanswered = failAfterOneRemoval || lostAnswers-- > 0
            failAfterOneRemoval = false
            return if (unanswered) PlaylistWriteResult.Failed else result
        }

        override suspend fun reorder(
            playlistId: String,
            current: List<ServerPlaylistEntry>,
            target: List<ServerPlaylistEntry>
        ): PlaylistWriteResult<Unit> = reorderByMoving(current, target) { entryId, index, after -> move(playlistId, entryId, index, after) }

        private fun move(
            playlistId: String,
            entryId: String,
            index: Int,
            after: String?
        ): PlaylistWriteResult<Unit> = answer(playlistId, "move $entryId $index") { entries ->
            val entry = entries.first { it.entryId == entryId }
            entries.remove(entry)
            entries.add(index, entry)
            entries.getOrNull(index - 1)?.entryId shouldBe after
            Unit
        }

        override suspend fun rename(
            playlistId: String,
            name: String
        ): PlaylistWriteResult<Unit> = answer(playlistId, "rename $name") {
            names[playlistId] = name
        }

        override suspend fun delete(playlistId: String): PlaylistWriteResult<Unit> = answer(playlistId, "delete") {
            playlists.remove(playlistId)
            Unit
        }

        private fun <T> answer(
            playlistId: String,
            call: String? = null,
            block: (MutableList<ServerPlaylistEntry>) -> T
        ): PlaylistWriteResult<T> {
            val entries = playlists[playlistId]
            return when {
                offline -> PlaylistWriteResult.Failed
                refuse -> PlaylistWriteResult.Refused
                entries == null -> PlaylistWriteResult.PlaylistGone
                else -> PlaylistWriteResult.Success(block(entries)).also { call?.let(calls::add) }
            }
        }
    }

    private companion object {
        const val A = "jellyfin://item/a"
        const val B = "jellyfin://item/b"
        const val C = "jellyfin://item/c"
        const val UNKNOWN = "jellyfin://item/video"
        val MANY = List(250) { index -> "jellyfin://item/$index" }
    }
}
