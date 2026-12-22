package com.simplecityapps.provider.plex

import com.simplecityapps.mediaprovider.server.ServerConnection
import com.simplecityapps.shuttle.analytics.ConnectionKind
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlin.test.Test
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest

class PlexConnectionsTest {
    private val remoteHttp = ServerConnection("http://198.51.100.4:32400")
    private val remoteHttps = ServerConnection("https://198-51-100-4.aaaa.plex.direct:32400")
    private val localHttp = ServerConnection("http://192.168.1.20:32400", local = true)
    private val localHttps = ServerConnection("https://192-168-1-20.aaaa.plex.direct:32400", local = true)
    private val relay = ServerConnection("https://10-0-0-1.aaaa.plex.direct:8443", relay = true)

    @Test
    fun `local comes before remote - the relay last - and https before http within each`() {
        orderConnections(listOf(relay, remoteHttp, localHttp, remoteHttps, localHttps)) shouldContainExactly
            listOf(localHttps, localHttp, remoteHttps, remoteHttp, relay)
    }

    @Test
    fun `the chosen uri's kind comes from Plex's own local and relay flags and the uri's scheme`() {
        val connections = listOf(remoteHttps, localHttps, relay)

        connectionKindOf(connections, localHttps.uri) shouldBe ConnectionKind.LocalHttps
        connectionKindOf(connections, remoteHttps.uri) shouldBe ConnectionKind.RemoteHttps
        connectionKindOf(connections, relay.uri) shouldBe ConnectionKind.Relay
    }

    @Test
    fun `a local connection answering on its plain http twin is local http`() {
        val local = ServerConnection("https://192-168-1-20.aaaa.plex.direct:32400", local = true, address = "192.168.1.20", port = 32400)

        connectionKindOf(listOf(local), "http://192.168.1.20:32400") shouldBe ConnectionKind.LocalHttp
    }

    @Test
    fun `only a local connection is followed by its plain http twin - remote and relay connections have none`() {
        val local = ServerConnection("https://192-168-1-20.aaaa.plex.direct:32400", local = true, address = "192.168.1.20", port = 32400)
        val remote = ServerConnection("https://198-51-100-4.aaaa.plex.direct:32400", address = "198.51.100.4", port = 32400)
        val relayWithAddress = ServerConnection("https://10-0-0-1.aaaa.plex.direct:8443", relay = true, address = "10.0.0.1", port = 8443)

        probeUris(listOf(relayWithAddress, remote, local)) shouldContainExactly listOf(
            "https://192-168-1-20.aaaa.plex.direct:32400",
            "http://192.168.1.20:32400",
            "https://198-51-100-4.aaaa.plex.direct:32400",
            "https://10-0-0-1.aaaa.plex.direct:8443",
        )
    }

    @Test
    fun `an IPv6 address is bracketed in its plain http twin`() {
        val local = ServerConnection("https://fd00-0-0-0-0-0-0-20.aaaa.plex.direct:32400", local = true, address = "fd00::20", port = 32400)

        probeUris(listOf(local)) shouldContainExactly listOf("https://fd00-0-0-0-0-0-0-20.aaaa.plex.direct:32400", "http://[fd00::20]:32400")
    }

    @Test
    fun `a twin that duplicates a listed http connection is probed once`() {
        val https = ServerConnection("https://192-168-1-20.aaaa.plex.direct:32400", local = true, address = "192.168.1.20", port = 32400)
        val http = ServerConnection("http://192.168.1.20:32400", local = true, address = "192.168.1.20", port = 32400)

        probeUris(listOf(https, http)) shouldContainExactly listOf("https://192-168-1-20.aaaa.plex.direct:32400", "http://192.168.1.20:32400")
    }

    @Test
    fun `a server whose plex direct uri is unreachable connects on its LAN http address`() = runTest {
        val local = ServerConnection("https://192-168-1-20.aaaa.plex.direct:32400", local = true, address = "192.168.1.20", port = 32400)
        val relay = ServerConnection("https://10-0-0-1.aaaa.plex.direct:8443", relay = true, address = "10.0.0.1", port = 8443)

        firstReachable(listOf(relay, local)) { uri -> uri == "http://192.168.1.20:32400" } shouldBe "http://192.168.1.20:32400"
    }

    @Test
    fun `the first connection in order that answers wins - even when a later one answers sooner`() = runTest {
        val reachable = firstReachable(listOf(relay, remoteHttps, localHttps)) { uri -> uri != localHttps.uri }

        reachable shouldBe remoteHttps.uri
    }

    @Test
    fun `a preferred connection that hangs doesn't hold up the answer once it's known - the rest are cancelled`() = runTest {
        val reachable = firstReachable(listOf(localHttps, remoteHttps)) { uri ->
            if (uri == localHttps.uri) true else awaitCancellation()
        }

        reachable shouldBe localHttps.uri
    }

    @Test
    fun `no answer from any connection is null`() = runTest {
        firstReachable(listOf(localHttps, relay)) { false }.shouldBeNull()
    }

    @Test
    fun `a connection matches its uri - or its plain address on its port - whatever the scheme`() {
        val connection = ServerConnection("https://192-168-1-20.aaaa.plex.direct:32400", local = true, address = "192.168.1.20", port = 32400)

        connection.matches("https://192-168-1-20.aaaa.plex.direct:32400") shouldBe true
        connection.matches("http://192.168.1.20:32400") shouldBe true
        connection.matches("http://192.168.1.20:32401") shouldBe false
        connection.matches("http://192.168.1.21:32400") shouldBe false
        connection.matches("not a url at all") shouldBe false
    }
}
