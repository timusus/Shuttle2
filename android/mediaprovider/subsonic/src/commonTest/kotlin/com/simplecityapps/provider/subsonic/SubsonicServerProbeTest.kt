package com.simplecityapps.provider.subsonic

import com.simplecityapps.mediaprovider.server.ProbeVerdict
import com.simplecityapps.networking.createHttpClient
import com.simplecityapps.provider.subsonic.http.SubsonicService
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import com.simplecityapps.shuttle.persistence.SecurePreferenceManager
import com.simplecityapps.shuttle.server.ServerConnectionStore
import com.simplecityapps.shuttle.server.ServerOrigin
import io.kotest.matchers.shouldBe
import io.ktor.client.engine.mock.MockEngine
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlinx.coroutines.runBlocking
import kotlinx.io.IOException

/** runBlocking, not runTest: virtual time would run the probe's timeout out before the fake server answers. */
class SubsonicServerProbeTest {
    private val subsonic = TestSubsonic()

    private val serverConnections = ServerConnectionStore(SecurePreferenceManager(InMemoryKeyValueStore()))

    private val probe = SubsonicServerProbe(subsonic.service, serverConnections)

    @AfterTest
    fun tearDown() {
        subsonic.close()
    }

    private fun answer(fixture: String?, code: Int = 200, delayMs: Long = 0): ProbeVerdict = runBlocking {
        subsonic.server.respond(TestSubsonic.PING, fixture, code = code, delayMs = delayMs)
        probe.probe(subsonic.server.address)
    }

    private fun failingWith(error: IOException): ProbeVerdict = runBlocking {
        val service = SubsonicService(createHttpClient(MockEngine { throw error }, connectivity = { true }), clientName = "Shuttle", secureRandom = Random(1))
        SubsonicServerProbe(service, serverConnections).probe(ADDRESS)
    }

    @Test
    fun `an OpenSubsonic refusal still names the server`() {
        answer("error_wrong_credentials.json") shouldBe ProbeVerdict.Found(MediaProviderType.Subsonic, "navidrome", "0.64.2 (10114574)")
    }

    @Test
    fun `a plain Subsonic server is found without a name`() {
        answer("ping_subsonic.json") shouldBe ProbeVerdict.Found(MediaProviderType.Subsonic, name = null, version = null)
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
        answer("ping.json", delayMs = 10_000) shouldBe ProbeVerdict.NoAnswer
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
        const val ADDRESS = "https://nas:4533"
    }
}
