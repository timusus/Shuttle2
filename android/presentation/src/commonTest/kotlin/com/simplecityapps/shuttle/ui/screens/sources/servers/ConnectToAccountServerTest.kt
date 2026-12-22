package com.simplecityapps.shuttle.ui.screens.sources.servers

import com.simplecityapps.fakes.FakePinAuthentication
import com.simplecityapps.fakes.RecordingAnalytics
import com.simplecityapps.mediaprovider.server.PlexAddressError
import com.simplecityapps.mediaprovider.server.ServerUnreachable
import com.simplecityapps.mediaprovider.server.TriedConnection
import com.simplecityapps.mediaprovider.server.TriedKind
import com.simplecityapps.shuttle.analytics.MonetisationAnalytics
import com.simplecityapps.shuttle.analytics.SignInFailureClassifier
import com.simplecityapps.shuttle.analytics.SignInFailureReason
import com.simplecityapps.shuttle.model.MediaProviderType
import io.kotest.matchers.shouldBe
import kotlin.test.Test
import kotlinx.coroutines.test.runTest

class ConnectToAccountServerTest {
    private val plex = FakePinAuthentication()
    private val analytics = RecordingAnalytics()
    private val connect = ConnectToAccountServer(
        mapOf(MediaProviderType.Plex to plex),
        MonetisationAnalytics(analytics),
        SignInFailureClassifier { SignInFailureReason.Unreachable },
    )
    private val home = FakePinAuthentication.server("home", "Home")

    @Test
    fun `connecting to another server switches to it and records the sign-in`() = runTest {
        plex.signedInTo = "old"

        connect(MediaProviderType.Plex, home) shouldBe ConnectToAccountServer.Result.Success(switchedServer = true)

        plex.connected shouldBe listOf(home)
        analytics.events shouldBe listOf(RecordingAnalytics.Event("server_connected", mapOf("type" to "plex", "method" to "pin", "connection" to "remote_https")))
    }

    @Test
    fun `connecting to the server already signed in isn't a switch`() = runTest {
        plex.signedInTo = "home"

        connect(MediaProviderType.Plex, home) shouldBe ConnectToAccountServer.Result.Success(switchedServer = false)
    }

    @Test
    fun `a server none of whose connections answer is unreachable - with what was tried`() = runTest {
        val tried = listOf(TriedConnection(TriedKind.Local, "192.168.1.20"), TriedConnection(TriedKind.Relay, null))
        plex.connectFailure = ServerUnreachable("Home", tried)

        connect(MediaProviderType.Plex, home) shouldBe ConnectToAccountServer.Result.Unreachable(tried)
        analytics.events shouldBe listOf(
            RecordingAnalytics.Event("sign_in_failed", mapOf("type" to "plex", "method" to "pin", "reason" to "unreachable", "stage" to "discovery")),
        )
    }

    @Test
    fun `a typed address connects to the account server found there - and records the connection`() = runTest {
        val other = FakePinAuthentication.server("other", "Other")
        plex.addressServerId = "other"
        plex.signedInTo = "home"

        connect.toAddress(MediaProviderType.Plex, listOf(home, other), "http://192.168.1.20:32400") shouldBe ConnectToAccountServer.Result.Success(switchedServer = true)

        plex.connectedAt shouldBe listOf("http://192.168.1.20:32400")
        analytics.events shouldBe listOf(RecordingAnalytics.Event("server_connected", mapOf("type" to "plex", "method" to "pin", "connection" to "local_http")))
    }

    @Test
    fun `a typed address that fails reports why`() = runTest {
        plex.connectAtFailure = PlexAddressError.NotOnAccount

        connect.toAddress(MediaProviderType.Plex, listOf(home), "http://192.168.1.20:32400") shouldBe ConnectToAccountServer.Result.AddressFailed(PlexAddressError.NotOnAccount)
    }

    @Test
    fun `http to a public address is refused before the server is asked`() = runTest {
        connect.toAddress(MediaProviderType.Plex, listOf(home), "http://203.0.113.9:32400") shouldBe ConnectToAccountServer.Result.AddressFailed(PlexAddressError.Unencrypted)

        plex.connectedAt shouldBe emptyList()
    }

    @Test
    fun `an address with a query - fragment or userinfo is refused before the server is asked`() = runTest {
        listOf("http://1.2.3.4#.local", "http://plex.example.com?x.local", "http://1.2.3.4/#.local", "http://x.local@1.2.3.4", "http://user:pw@192.168.1.2").forEach {
            connect.toAddress(MediaProviderType.Plex, listOf(home), it) shouldBe ConnectToAccountServer.Result.AddressFailed(PlexAddressError.Invalid)
        }

        plex.connectedAt shouldBe emptyList()
    }

    @Test
    fun `a typed address that fails records no sign-in failure`() = runTest {
        plex.connectAtFailure = PlexAddressError.NotOnAccount

        connect.toAddress(MediaProviderType.Plex, listOf(home), "http://192.168.1.20:32400")

        analytics.events shouldBe emptyList()
    }

    @Test
    fun `a server that can't be reached fails with its message`() = runTest {
        plex.connectFailure = IllegalStateException("Couldn't reach Home.")

        connect(MediaProviderType.Plex, home) shouldBe ConnectToAccountServer.Result.Failure("Couldn't reach Home.")
        analytics.events shouldBe listOf(
            RecordingAnalytics.Event("sign_in_failed", mapOf("type" to "plex", "method" to "pin", "reason" to "unreachable", "stage" to "discovery")),
        )
    }
}
