package com.simplecityapps.provider.emby

import com.simplecityapps.mediaprovider.ClientIdentity
import com.simplecityapps.mediaprovider.PlaylistWriteResult
import com.simplecityapps.mediaprovider.ServerPlaylistEntry
import com.simplecityapps.mediaprovider.server.AuthenticatedCredentials
import com.simplecityapps.mediaprovider.server.FixtureServer
import com.simplecityapps.mediaprovider.server.ServerCredentialStore
import com.simplecityapps.mediaprovider.server.StreamProfile
import com.simplecityapps.mediaprovider.server.bodyText
import com.simplecityapps.mediaprovider.server.mediabrowser.MediaBrowserPlaylistWriter
import com.simplecityapps.networking.createHttpClient
import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import com.simplecityapps.shuttle.persistence.SecurePreferenceManager
import io.kotest.matchers.shouldBe
import io.ktor.http.HttpMethod
import kotlin.test.Test
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

class EmbyPlaylistWriterTest {
    private val server = FixtureServer("emby")
    private val client = createHttpClient(server.engine)

    private val credentialStore = ServerCredentialStore(SecurePreferenceManager(InMemoryKeyValueStore()), "emby").apply {
        address = server.address
        authenticatedCredentials = AuthenticatedCredentials(accessToken = "token123", userId = "user456", canDownload = false)
    }

    private val clientIdentity = ClientIdentity(id = "device-1", clientName = "Shuttle2.0", version = "1.0", deviceName = "TestDevice")

    private val authenticationManager = EmbyAuthenticationManager(
        httpClient = client,
        credentialStore = credentialStore,
        clientIdentity = clientIdentity,
        streamProfile = StreamProfile.Android
    )

    private val writer = MediaBrowserPlaylistWriter(authenticationManager, client, clientIdentity)

    private val items = "/Playlists/pl1/Items"

    @Test
    fun `renames the playlist by sending its whole item back with the new name`() = runTest {
        server.respond("/Users/user456/Items/pl1", "playlist_item.json")
        server.respond("/Items/pl1", code = 204, method = "POST")

        writer.rename("pl1", "Night drive") shouldBe PlaylistWriteResult.Success(Unit)

        val sent = Json.parseToJsonElement(server.requestsTo("/Items/pl1").single().bodyText).jsonObject
        sent["Name"] shouldBe JsonPrimitive("Night drive")
        // The rest of the item goes back as it was, so the update doesn't clear it
        sent["Tags"] shouldBe JsonArray(listOf(JsonPrimitive("summer")))
        sent["ProviderIds"] shouldBe JsonObject(emptyMap())
    }

    @Test
    fun `a playlist that can't be read isn't renamed`() = runTest {
        writer.rename("pl1", "Night drive") shouldBe PlaylistWriteResult.PlaylistGone

        server.requestsTo("/Items/pl1") shouldBe emptyList()
    }

    @Test
    fun `deletes the playlist's item`() = runTest {
        server.respond("/Items/pl1", code = 204, method = "DELETE")

        writer.delete("pl1") shouldBe PlaylistWriteResult.Success(Unit)

        server.requestsTo("/Items/pl1").single().method shouldBe HttpMethod.Delete
    }

    @Test
    fun `reads every entry of the playlist with its entry id and song path`() = runTest {
        server.respond(items, "playlist_entries.json")

        writer.entries("pl1") shouldBe PlaylistWriteResult.Success(
            listOf(
                ServerPlaylistEntry("entry-1", "emby://item/song-1"),
                ServerPlaylistEntry("entry-2", "emby://item/video-1"),
                ServerPlaylistEntry("entry-3", "emby://item/song-3")
            )
        )
        val request = server.requestsTo(items).single()
        request.url.parameters["userId"] shouldBe "user456"
        // Every entry, whatever its type, so an index is the entry's place in the playlist
        request.url.parameters["includeItemTypes"] shouldBe null
        request.headers["X-Emby-Token"] shouldBe "token123"
    }

    @Test
    fun `adds songs by item id with a POST`() = runTest {
        server.respond(items, code = 204, method = "POST")

        writer.add("pl1", listOf("emby://item/song-1", "emby://item/song-2")) shouldBe PlaylistWriteResult.Success(Unit)

        val request = server.requestsTo(items).single()
        request.method shouldBe HttpMethod.Post
        request.url.parameters["ids"] shouldBe "song-1,song-2"
        request.url.parameters["userId"] shouldBe "user456"
    }

    @Test
    fun `removes entries by entry id with a DELETE`() = runTest {
        server.respond(items, code = 204, method = "DELETE")

        writer.remove("pl1", listOf("entry-1", "entry-3")) shouldBe PlaylistWriteResult.Success(Unit)

        val request = server.requestsTo(items).single()
        request.method shouldBe HttpMethod.Delete
        request.url.parameters["entryIds"] shouldBe "entry-1,entry-3"
    }

    @Test
    fun `moves an entry to its new index`() = runTest {
        server.respond("$items/entry-3/Move/0", code = 204, method = "POST")

        val (first, third) = listOf("entry-1", "entry-3").map { id -> ServerPlaylistEntry(id, "emby://item/$id") }
        writer.reorder("pl1", listOf(first, third), listOf(third, first)) shouldBe PlaylistWriteResult.Success(Unit)

        server.requestsTo("$items/entry-3/Move/0").single().method shouldBe HttpMethod.Post
    }

    @Test
    fun `a playlist the server doesn't have is gone`() = runTest {
        // FixtureServer answers anything it wasn't told about with a 404
        writer.add("pl1", listOf("emby://item/song-1")) shouldBe PlaylistWriteResult.PlaylistGone
    }

    @Test
    fun `an edit the user may not make is refused`() = runTest {
        server.respond(items, code = 403, method = "POST")

        writer.add("pl1", listOf("emby://item/song-1")) shouldBe PlaylistWriteResult.Refused
    }

    @Test
    fun `signed out - nothing is sent and the edit waits`() = runTest {
        credentialStore.authenticatedCredentials = null

        writer.add("pl1", listOf("emby://item/song-1")) shouldBe PlaylistWriteResult.Failed
        server.requests shouldBe emptyList()
    }
}
