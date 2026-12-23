package com.simplecityapps.provider.jellyfin

import com.simplecityapps.mediaprovider.server.FixtureServer
import com.simplecityapps.mediaprovider.server.ProbeVerdict
import com.simplecityapps.mediaprovider.server.mediabrowser.MediaBrowserServerProbe
import com.simplecityapps.networking.createHttpClient
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import com.simplecityapps.shuttle.persistence.SecurePreferenceManager
import com.simplecityapps.shuttle.server.ServerConnectionStore
import com.simplecityapps.shuttle.server.ServerOrigin
import io.kotest.matchers.shouldBe
import io.ktor.client.engine.mock.MockEngine
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlinx.coroutines.runBlocking
import kotlinx.io.IOException

/** runBlocking, not runTest: virtual time would run the probe's timeout out before the fake server answers. */
class JellyfinServerProbeTest {
    private val server = FixtureServer("jellyfin")

    private val serverConnections = ServerConnectionStore(SecurePreferenceManager(InMemoryKeyValueStore()))

    private val probe = MediaBrowserServerProbe(createHttpClient(server.engine), serverConnections)

    @AfterTest
    fun tearDown() {
        server.close()
    }

    private fun answer(fixture: String?, code: Int = 200, delayMs: Long = 0): ProbeVerdict = runBlocking {
        server.respond(PATH, fixture, code = code, delayMs = delayMs)
        probe.probe(server.address)
    }

    private fun failingWith(error: IOException): ProbeVerdict = runBlocking {
        MediaBrowserServerProbe(createHttpClient(MockEngine { throw error }, connectivity = { true }), serverConnections).probe(ADDRESS)
    }

    @Test
    fun `a Jellyfin server is found with its name and version`() {
        answer("system_info_public.json") shouldBe ProbeVerdict.Found(MediaProviderType.Jellyfin, "attic", "10.10.7")
    }

    @Test
    fun `an Emby server is found as Emby`() {
        answer("emby_system_info_public.json") shouldBe ProbeVerdict.Found(MediaProviderType.Emby, "cellar", "4.8.11.0")
    }

    @Test
    fun `a server naming itself Emby is found as Emby`() {
        answer("emby_named_system_info_public.json") shouldBe ProbeVerdict.Found(MediaProviderType.Emby, "cellar", "4.8.11.0")
    }

    @Test
    fun `an HTML page is not a media server`() {
        answer("login_page.html") shouldBe ProbeVerdict.NotAMediaServer
    }

    @Test
    fun `an error status is not a media server`() {
        answer(fixture = null, code = 404) shouldBe ProbeVerdict.NotAMediaServer
    }

    @Test
    fun `a server slower than the timeout is no answer`() {
        answer("system_info_public.json", delayMs = 10_000) shouldBe ProbeVerdict.NoAnswer
    }

    @Test
    fun `a refused connection is no answer`() {
        failingWith(IOException("Connection refused")) shouldBe ProbeVerdict.NoAnswer
    }

    @Test
    fun `a refused certificate is a TLS failure with its fingerprint`() {
        serverConnections.recordRejectedCertificate(ServerOrigin.parse(ADDRESS)!!, "AB:CD")

        val verdict = failingWith(IOException("Untrusted certificate"))

        verdict shouldBe ProbeVerdict.TlsFailed(serverConnections.rejectedCertificate(ServerOrigin.parse(ADDRESS)!!))
    }

    private companion object {
        const val PATH = "/System/Info/Public"
        const val ADDRESS = "https://nas:8920"
    }
}
