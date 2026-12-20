package com.simplecityapps.provider.plex.http

import com.simplecityapps.mediaprovider.ClientIdentity
import com.simplecityapps.mediaprovider.server.FixtureServer
import com.simplecityapps.networking.createHttpClient
import io.kotest.matchers.shouldBe
import kotlin.test.Test
import kotlinx.coroutines.test.runTest

class PlexClientHeadersTest {
    @Test
    fun `plexClientHeaders emits the client identity on every field`() {
        val clientIdentity = ClientIdentity(id = "device-1", clientName = "Shuttle2.0", version = "2026.09.24", deviceName = "Pixel")

        plexClientHeaders(clientIdentity) shouldBe mapOf(
            "X-Plex-Client-Identifier" to "device-1",
            "X-Plex-Product" to "Shuttle2.0",
            "X-Plex-Version" to "2026.09.24",
            "X-Plex-Platform" to PLEX_PLATFORM,
            "X-Plex-Device-Name" to "Pixel"
        )
    }

    @Test
    fun `the client id is read on the first request - not when the client is built`() = runTest {
        var reads = 0
        val clientIdentity = ClientIdentity({ reads++.toString() }, "Shuttle2.0", "2026.09.24", "Pixel")
        FixtureServer("plex").use { server ->
            server.respond("/library/sections", "sections.json")

            val client = createHttpClient(server.engine) { sendPlexClientHeaders(clientIdentity) }
            reads shouldBe 0

            ItemsService(client).sections(server.address, "home-token")

            server.requests.single().headers["X-Plex-Client-Identifier"] shouldBe "0"
            reads shouldBe 1
        }
    }
}
