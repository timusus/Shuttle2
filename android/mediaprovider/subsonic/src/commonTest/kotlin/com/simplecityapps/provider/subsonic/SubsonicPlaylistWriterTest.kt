package com.simplecityapps.provider.subsonic

import com.simplecityapps.mediaprovider.PlaylistEdit
import com.simplecityapps.mediaprovider.PlaylistWriteResult
import com.simplecityapps.mediaprovider.ServerPlaylistSync
import com.simplecityapps.mediaprovider.server.LoginCredentials
import com.simplecityapps.mediaprovider.server.ServerCredentialStore
import com.simplecityapps.networking.createHttpClient
import com.simplecityapps.provider.subsonic.http.SubsonicService
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import com.simplecityapps.shuttle.persistence.SecurePreferenceManager
import com.simplecityapps.shuttle.persistence.SourceStateStore
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.network.sockets.SocketTimeoutException
import io.ktor.client.plugins.HttpRequestRetry
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.forms.FormDataContent
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.Parameters
import io.ktor.http.headersOf
import kotlin.random.Random
import kotlin.test.Test
import kotlinx.coroutines.test.runTest

class SubsonicPlaylistWriterTest {
    private val server = FakePlaylistServer()

    /** Retries as the iOS client does (`HttpClientFactory.ios.kt`). */
    private val client = createHttpClient(server.engine) {
        install(HttpRequestRetry) {
            maxRetries = 1
            retryOnExceptionIf { request, cause -> request.method == HttpMethod.Get && cause is SocketTimeoutException }
            constantDelay(millis = 300, randomizationMs = 0)
        }
    }
    private val service = SubsonicService(client, clientName = "Shuttle", secureRandom = Random(1))
    private val preferences = SecurePreferenceManager(InMemoryKeyValueStore())
    private val authenticationManager = SubsonicAuthenticationManager(service, ServerCredentialStore(preferences, "subsonic"), preferences)
    private val writer = SubsonicPlaylistWriter(authenticationManager, service)

    private suspend fun signIn(formPost: Boolean = true) {
        server.formPost = formPost
        authenticationManager.setAddress(ADDRESS)
        authenticationManager.authenticate(ADDRESS, LoginCredentials("shuttle", "sesame")).getOrThrow()
        server.writes.clear()
    }

    private suspend fun entries() = (writer.entries("p1") as PlaylistWriteResult.Success).value

    private suspend fun remove(vararg indexes: Int): PlaylistWriteResult<Unit> {
        val entries = entries()
        return writer.remove("p1", indexes.map { entries[it].entryId })
    }

    private suspend fun reorder(vararg order: Int): PlaylistWriteResult<Unit> {
        val entries = entries()
        return writer.reorder("p1", entries, order.map { entries[it] })
    }

    @Test
    fun `adds songs to the end of the playlist in order`() = runTest {
        signIn()
        server.songs = listOf("a")

        writer.add("p1", listOf(songPath("b"), songPath("c d"))) shouldBe SUCCESS

        server.songs shouldBe listOf("a", "b", "c d")
    }

    @Test
    fun `renames and deletes the playlist`() = runTest {
        signIn()

        writer.rename("p1", "Road trip") shouldBe SUCCESS
        server.name shouldBe "Road trip"

        writer.delete("p1") shouldBe SUCCESS
        server.exists shouldBe false
    }

    @Test
    fun `removes only the chosen entry of a song the playlist holds twice`() = runTest {
        signIn()
        server.songs = listOf("a", "b", "a", "c")

        remove(2) shouldBe SUCCESS

        server.songs shouldBe listOf("a", "b", "c")
    }

    @Test
    fun `reorders by removing and adding back everything from the first entry out of place`() = runTest {
        signIn()
        server.songs = listOf("a", "b", "c", "d")

        reorder(0, 3, 1, 2) shouldBe SUCCESS

        server.songs shouldBe listOf("a", "d", "b", "c")
        server.writes.single().parameters.getAll("songIndexToRemove") shouldBe listOf("1", "2", "3")
    }

    @Test
    fun `a playlist that changed since it was read is left alone - to be tried again`() = runTest {
        signIn()
        server.songs = listOf("a", "b", "c")
        val read = entries()
        server.songs = listOf("b", "a", "c")

        writer.remove("p1", listOf(read[0].entryId)) shouldBe PlaylistWriteResult.Failed
        writer.reorder("p1", read, read.reversed()) shouldBe PlaylistWriteResult.Failed

        server.writes shouldBe emptyList()
    }

    @Test
    fun `entries the server counts but doesn't return stop removing and reordering - not other edits`() = runTest {
        signIn()
        server.songs = listOf("a", "b")
        server.hidden = 1

        remove(0) shouldBe PlaylistWriteResult.Refused
        reorder(1, 0) shouldBe PlaylistWriteResult.Refused
        server.writes shouldBe emptyList()

        writer.add("p1", listOf(songPath("c"))) shouldBe SUCCESS
        writer.rename("p1", "Road trip") shouldBe SUCCESS
        writer.delete("p1") shouldBe SUCCESS
    }

    @Test
    fun `entries counted only by the playlist listing stop removing and reordering`() = runTest {
        signIn()
        server.songs = listOf("a", "b")
        server.hidden = 1
        server.readCountsHidden = false

        remove(0) shouldBe PlaylistWriteResult.Refused
        reorder(1, 0) shouldBe PlaylistWriteResult.Refused
        server.writes shouldBe emptyList()
    }

    @Test
    fun `a listing with no song count leaves the count of the playlist itself to go by`() = runTest {
        signIn()
        server.songs = listOf("a", "b")
        server.listsCount = false
        server.hidden = 1

        remove(0) shouldBe PlaylistWriteResult.Refused
        server.hidden = 0
        remove(0) shouldBe SUCCESS
    }

    @Test
    fun `nothing is removed from a playlist that can't be found in the listing`() = runTest {
        signIn()
        server.songs = listOf("a", "b")

        server.listed = false
        remove(0) shouldBe PlaylistWriteResult.Refused

        server.listError = 0
        remove(0) shouldBe PlaylistWriteResult.Failed

        server.writes shouldBe emptyList()
    }

    @Test
    fun `errors from the edit itself say whether it can ever be made`() = runTest {
        server.songs = listOf("a")

        // Signs in for each, as a rejected key (44) signs out
        suspend fun addFailingWith(code: Int): PlaylistWriteResult<Unit> {
            signIn()
            server.writeError = code
            return writer.add("p1", listOf(songPath("b")))
        }

        listOf(0, 20, 30, 41, 42, 43, 44).forEach { code ->
            withClue(code) { addFailingWith(code) shouldBe PlaylistWriteResult.Failed }
        }
        // 70 here is a song to add that's gone: the playlist was read just before
        listOf(10, 50, 70).forEach { code ->
            withClue(code) { addFailingWith(code) shouldBe PlaylistWriteResult.Refused }
        }
    }

    @Test
    fun `an edit that timed out isn't sent again by the client`() = runTest {
        signIn(formPost = false)
        server.songs = listOf("a", "b", "c")
        server.loseNextAnswer = true

        remove(0) shouldBe PlaylistWriteResult.Failed

        server.songs shouldBe listOf("b", "c")
    }

    @Test
    fun `an edit the server answers ok to but doesn't make is refused`() = runTest {
        signIn()
        server.songs = listOf("a", "b")
        server.ignoreWrites = true

        writer.add("p1", listOf(songPath("c"))) shouldBe PlaylistWriteResult.Refused
        remove(0) shouldBe PlaylistWriteResult.Refused
        reorder(1, 0) shouldBe PlaylistWriteResult.Refused
        writer.rename("p1", "Road trip") shouldBe PlaylistWriteResult.Refused
        writer.delete("p1") shouldBe PlaylistWriteResult.Refused
    }

    @Test
    fun `renaming a playlist to the name it has succeeds`() = runTest {
        signIn()

        writer.rename("p1", server.name) shouldBe SUCCESS
    }

    @Test
    fun `an edit the server took isn't sent again when reading it back fails`() = runTest {
        signIn()
        server.afterWrite = { server.error = 0 }

        writer.add("p1", listOf(songPath("a"))) shouldBe SUCCESS
    }

    @Test
    fun `server errors say whether the edit can ever be made`() = runTest {
        signIn()

        mapOf(
            0 to PlaylistWriteResult.Failed,
            50 to PlaylistWriteResult.Refused,
            70 to PlaylistWriteResult.PlaylistGone
        ).forEach { (code, result) ->
            server.error = code
            writer.rename("p1", "Road trip") shouldBe result
            writer.delete("p1") shouldBe result
        }
    }

    @Test
    fun `a response without the playlist is tried again`() = runTest {
        signIn()
        server.noPayload = true

        writer.entries("p1") shouldBe PlaylistWriteResult.Failed
        writer.add("p1", listOf(songPath("a"))) shouldBe PlaylistWriteResult.Failed
    }

    @Test
    fun `a server with formPost gets many songs and the credentials in the body`() = runTest {
        signIn()
        val songs = List(100) { index -> "song-$index" }

        writer.add("p1", songs.map(::songPath)) shouldBe SUCCESS

        val request = server.writes.single()
        request.method shouldBe HttpMethod.Post
        request.url.encodedQuery shouldBe ""
        request.parameters["u"] shouldBe "shuttle"
        server.songs shouldBe songs
    }

    @Test
    fun `a server without formPost gets a GET`() = runTest {
        signIn(formPost = false)

        writer.add("p1", listOf(songPath("a"), songPath("b"))) shouldBe SUCCESS

        server.writes.single().method shouldBe HttpMethod.Get
        server.songs shouldBe listOf("a", "b")
    }

    @Test
    fun `removing a song the server no longer holds sends nothing`() = runTest {
        signIn()
        server.songs = listOf("a")
        val sync = ServerPlaylistSync(setOf(writer), SourceStateStore(InMemoryKeyValueStore()), backgroundScope)

        sync.enqueue(MediaProviderType.Subsonic, PlaylistEdit.Remove("p1", listOf(songPath("b"))))
        sync.send(MediaProviderType.Subsonic)

        server.writes shouldBe emptyList()
        sync.pendingPlaylistIds(MediaProviderType.Subsonic) shouldBe emptySet()
    }

    @Test
    fun `a reorder whose answer was lost isn't made twice`() = runTest {
        signIn()
        server.songs = listOf("a", "b", "c")
        server.loseNextAnswer = true
        val sync = ServerPlaylistSync(setOf(writer), SourceStateStore(InMemoryKeyValueStore()), backgroundScope)

        sync.enqueue(MediaProviderType.Subsonic, PlaylistEdit.Reorder("p1", listOf("c", "a", "b").map(::songPath)))
        repeat(2) { sync.send(MediaProviderType.Subsonic) }

        server.songs shouldBe listOf("c", "a", "b")
        server.writes.size shouldBe 1
    }

    /** As for the other servers: the queue can't tell a lost answer from an add that never arrived. */
    @Test
    fun `an add whose answer was lost is sent again`() = runTest {
        signIn()
        server.loseNextAnswer = true
        val sync = ServerPlaylistSync(setOf(writer), SourceStateStore(InMemoryKeyValueStore()), backgroundScope)

        sync.enqueue(MediaProviderType.Subsonic, PlaylistEdit.Add("p1", listOf(songPath("a"))))
        repeat(2) { sync.send(MediaProviderType.Subsonic) }

        server.songs shouldBe listOf("a", "a")
    }

    private companion object {
        const val ADDRESS = "http://music.test"
        val SUCCESS = PlaylistWriteResult.Success(Unit)
    }
}

private val HttpRequestData.parameters: Parameters get() = (body as? FormDataContent)?.formData ?: url.parameters

/** A Subsonic server holding one playlist, `p1`, which it edits as `updatePlaylist` says: removals first, then additions. */
private class FakePlaylistServer {
    var songs = emptyList<String>()
    var name = "Mixtape"
    var exists = true
    var formPost = true

    /** Entries counted in `songCount` but not returned. */
    var hidden = 0

    /** Whether `getPlaylist` counts them too: gonic doesn't, only its `getPlaylists` does. */
    var readCountsHidden = true

    /** Whether `getPlaylists` lists the playlist, gives it a `songCount`, or fails with an error code. */
    var listed = true
    var listsCount = true
    var listError: Int? = null

    /** Every `updatePlaylist` fails with this Subsonic error code. */
    var writeError: Int? = null

    /** Answers "ok" to an edit and does nothing. */
    var ignoreWrites = false

    /** Makes the next edit, then fails the request. */
    var loseNextAnswer = false

    /** Every playlist request fails with this Subsonic error code. */
    var error: Int? = null
    var noPayload = false
    var afterWrite: () -> Unit = {}

    /** The `updatePlaylist` and `deletePlaylist` requests made. */
    val writes = mutableListOf<HttpRequestData>()

    val engine = MockEngine { request ->
        val method = request.url.encodedPath.substringAfterLast('/').removeSuffix(".view")
        val code = error
        val write = method == "updatePlaylist" || method == "deletePlaylist"
        if (write) writes += request
        val body = when {
            method == "ping" -> ok(""","openSubsonic":true""")

            method == "getOpenSubsonicExtensions" -> ok(if (formPost) ""","openSubsonicExtensions":[{"name":"formPost"}]""" else "")

            code != null -> failed(code)

            !exists -> failed(70)

            method == "getPlaylists" -> listError?.let(::failed) ?: ok(""","playlists":{"playlist":[${if (listed) listing() else ""}]}""")

            method == "getPlaylist" -> if (noPayload) ok("") else ok(""","playlist":{"id":"p1","name":"$name","songCount":${songs.size + if (readCountsHidden) hidden else 0},"entry":[${songs.joinToString(",") { """{"id":"$it"}""" }}]}""")

            write && writeError != null -> failed(writeError!!)

            else -> {
                if (!ignoreWrites) write(method, request.parameters)
                afterWrite()
                ok("")
            }
        }
        if (write && loseNextAnswer) {
            loseNextAnswer = false
            throw SocketTimeoutException("The answer was lost")
        }
        respond(body, headers = headersOf(HttpHeaders.ContentType, "application/json"))
    }

    private fun listing() = if (listsCount) """{"id":"p1","songCount":${songs.size + hidden}}""" else """{"id":"p1"}"""

    private fun write(
        method: String,
        parameters: Parameters
    ) {
        if (method == "deletePlaylist") {
            exists = false
            return
        }
        name = parameters["name"] ?: name
        val removed = parameters.getAll("songIndexToRemove").orEmpty().map(String::toInt).toSet()
        songs = songs.filterIndexed { index, _ -> index !in removed } + parameters.getAll("songIdToAdd").orEmpty()
    }

    private fun ok(payload: String) = """{"subsonic-response":{"status":"ok"$payload}}"""

    private fun failed(code: Int) = """{"subsonic-response":{"status":"failed","error":{"code":$code}}}"""
}
