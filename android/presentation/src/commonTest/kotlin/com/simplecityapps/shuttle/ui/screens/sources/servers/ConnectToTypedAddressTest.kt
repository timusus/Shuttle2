package com.simplecityapps.shuttle.ui.screens.sources.servers

import com.simplecityapps.fakes.FakePinAuthentication
import com.simplecityapps.fakes.RecordingAnalytics
import com.simplecityapps.mediaprovider.server.PlexAddressError
import com.simplecityapps.shuttle.analytics.MonetisationAnalytics
import com.simplecityapps.shuttle.model.MediaProviderType
import io.kotest.matchers.shouldBe
import kotlin.test.Test
import kotlinx.coroutines.test.runTest

class ConnectToTypedAddressTest {
    private val plex = FakePinAuthentication()
    private val analytics = RecordingAnalytics()
    private val connect = ConnectToTypedAddress(mapOf(MediaProviderType.Plex to plex), MonetisationAnalytics(analytics))
    private val home = FakePinAuthentication.server("home", "Home")

    @Test
    fun `a typed address connects to the account server found there - and records the connection`() = runTest {
        val other = FakePinAuthentication.server("other", "Other")
        plex.addressServerId = "other"
        plex.signedInTo = "home"

        connect(MediaProviderType.Plex, listOf(home, other), "http://192.168.1.20:32400") shouldBe ConnectToTypedAddress.Result.Success(switchedServer = true)

        plex.connectedAt shouldBe listOf("http://192.168.1.20:32400")
        analytics.events shouldBe listOf(RecordingAnalytics.Event("server_connected", mapOf("type" to "plex", "method" to "pin", "connection" to "local_http")))
    }

    @Test
    fun `a typed address that fails reports why`() = runTest {
        plex.connectAtFailure = PlexAddressError.NotOnAccount

        connect(MediaProviderType.Plex, listOf(home), "http://192.168.1.20:32400") shouldBe ConnectToTypedAddress.Result.Failed(PlexAddressError.NotOnAccount)
    }

    @Test
    fun `http to a public address is refused before the server is asked`() = runTest {
        connect(MediaProviderType.Plex, listOf(home), "http://203.0.113.9:32400") shouldBe ConnectToTypedAddress.Result.Failed(PlexAddressError.Unencrypted)

        plex.connectedAt shouldBe emptyList()
    }

    @Test
    fun `an address with a query - fragment or userinfo is refused before the server is asked`() = runTest {
        listOf("http://1.2.3.4#.local", "http://plex.example.com?x.local", "http://1.2.3.4/#.local", "http://x.local@1.2.3.4", "http://user:pw@192.168.1.2").forEach {
            connect(MediaProviderType.Plex, listOf(home), it) shouldBe ConnectToTypedAddress.Result.Failed(PlexAddressError.Invalid)
        }

        plex.connectedAt shouldBe emptyList()
    }

    @Test
    fun `a typed address that fails records no sign-in failure`() = runTest {
        plex.connectAtFailure = PlexAddressError.NotOnAccount

        connect(MediaProviderType.Plex, listOf(home), "http://192.168.1.20:32400")

        analytics.events shouldBe emptyList()
    }
}
