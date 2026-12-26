package com.simplecityapps.provider.jellyfin

import com.simplecityapps.mediaprovider.ClientIdentity
import com.simplecityapps.mediaprovider.server.FixtureServer
import com.simplecityapps.mediaprovider.server.QuickConnectCode
import com.simplecityapps.mediaprovider.server.QuickConnectPollState
import com.simplecityapps.mediaprovider.server.ServerCredentialStore
import com.simplecityapps.mediaprovider.server.StreamProfile
import com.simplecityapps.networking.createHttpClient
import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import com.simplecityapps.shuttle.persistence.SecurePreferenceManager
import io.kotest.matchers.shouldBe
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlinx.coroutines.test.runTest

/** Jellyfin Quick Connect sign-in (#505) against a fixture server serving JSON fixtures in the server's response shape. */
class JellyfinQuickConnectTest {
    private val server = FixtureServer("jellyfin")

    private val client = createHttpClient(server.engine)

    private val credentialStore = ServerCredentialStore(SecurePreferenceManager(InMemoryKeyValueStore()), "jellyfin")

    private val authenticationManager = JellyfinAuthenticationManager(
        httpClient = client,
        credentialStore = credentialStore,
        clientIdentity = ClientIdentity(id = "device-1", clientName = "Shuttle2.0", version = "2026.09.27", deviceName = "Pixel"),
        streamProfile = StreamProfile.Android
    )

    @AfterTest
    fun tearDown() {
        server.close()
    }

    @Test
    fun `Enabled reports what the server says`() = runTest {
        server.respond("/QuickConnect/Enabled", "quickconnect_enabled_true.json")

        authenticationManager.isQuickConnectEnabled(server.address) shouldBe true
    }

    @Test
    fun `an address with no Quick Connect route gives no answer`() = runTest {
        // No route registered: the fixture server answers with a 404, the way some other web server would.
        authenticationManager.isQuickConnectEnabled(server.address) shouldBe null
    }

    @Test
    fun `a server error gives no answer`() = runTest {
        server.respond("/QuickConnect/Enabled", code = 500)

        authenticationManager.isQuickConnectEnabled(server.address) shouldBe null
    }

    @Test
    fun `initiate posts and returns the code and secret`() = runTest {
        server.respond("/QuickConnect/Initiate", "quickconnect_initiate.json", method = "POST")

        val result = authenticationManager.initiateQuickConnect(server.address)

        result.getOrThrow() shouldBe QuickConnectCode(code = "123456", secret = "secret-1")
    }

    @Test
    fun `initiate falls back to GET when an older server rejects the POST`() = runTest {
        server.respond("/QuickConnect/Initiate", code = 404, method = "POST")
        server.respond("/QuickConnect/Initiate", "quickconnect_initiate.json", method = "GET")

        val result = authenticationManager.initiateQuickConnect(server.address)

        result.getOrThrow() shouldBe QuickConnectCode(code = "123456", secret = "secret-1")
        server.requestsTo("/QuickConnect/Initiate").map { it.method.value } shouldBe listOf("POST", "GET")
    }

    @Test
    fun `poll reports Pending until the server says the code was Authenticated`() = runTest {
        server.respond("/QuickConnect/Connect", "quickconnect_pending.json", query = mapOf("secret" to "secret-1"))

        authenticationManager.pollQuickConnect(server.address, "secret-1").getOrThrow() shouldBe QuickConnectPollState.Pending
    }

    @Test
    fun `poll reports Authenticated once approved`() = runTest {
        server.respond("/QuickConnect/Connect", "quickconnect_authenticated.json", query = mapOf("secret" to "secret-1"))

        authenticationManager.pollQuickConnect(server.address, "secret-1").getOrThrow() shouldBe QuickConnectPollState.Authenticated
    }

    @Test
    fun `poll reports Denied on a 401 - Jellyfin's only signal for an expired or rejected code`() = runTest {
        server.respond("/QuickConnect/Connect", code = 401, query = mapOf("secret" to "secret-1"))

        authenticationManager.pollQuickConnect(server.address, "secret-1").getOrThrow() shouldBe QuickConnectPollState.Denied
    }

    @Test
    fun `authenticate redeems the secret for a token - stored the same way a password sign-in's is`() = runTest {
        server.respond("/Users/AuthenticateWithQuickConnect", "quickconnect_authenticate.json", method = "POST")

        val result = authenticationManager.authenticateWithQuickConnect(server.address, "secret-1")

        result.getOrThrow().accessToken shouldBe "token-quickconnect"
        credentialStore.authenticatedCredentials?.accessToken shouldBe "token-quickconnect"
        credentialStore.loginCredentials shouldBe null
    }
}
