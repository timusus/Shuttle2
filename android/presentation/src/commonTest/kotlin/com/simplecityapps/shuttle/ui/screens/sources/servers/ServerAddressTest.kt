package com.simplecityapps.shuttle.ui.screens.sources.servers

import com.simplecityapps.mediaprovider.server.PlexAddressError
import io.kotest.matchers.shouldBe
import kotlin.test.Test

class ServerAddressTest {
    @Test
    fun `an address without a scheme gets http`() {
        serverAddress("192.168.1.10:8096") shouldBe "http://192.168.1.10:8096"
    }

    @Test
    fun `https and a path are kept`() {
        serverAddress("https://music.example.com/jellyfin") shouldBe "https://music.example.com/jellyfin"
    }

    @Test
    fun `surrounding spaces and trailing slashes are dropped`() {
        serverAddress("  http://server:8096//  ") shouldBe "http://server:8096"
    }

    @Test
    fun `no host is no address`() {
        serverAddress("") shouldBe null
        serverAddress("http://") shouldBe null
        serverAddress("https:///") shouldBe null
        serverAddress(":8096") shouldBe null
    }

    @Test
    fun `a bracketed IPv6 address is kept - with or without scheme - port and trailing slash`() {
        serverAddress("[fe80::1]:8096") shouldBe "http://[fe80::1]:8096"
        serverAddress("[fe80::1]") shouldBe "http://[fe80::1]"
        serverAddress("https://[2001:db8::10]:8920/") shouldBe "https://[2001:db8::10]:8920"
        serverAddress("http://[::1]:8096/jellyfin/") shouldBe "http://[::1]:8096/jellyfin"
    }

    @Test
    fun `a bare IPv6 address is bracketed`() {
        serverAddress("fe80::1") shouldBe "http://[fe80::1]"
        serverAddress("::1/") shouldBe "http://[::1]"
        serverAddress("https://2001:db8::10/") shouldBe "https://[2001:db8::10]"
        serverAddress("http://2001:db8::10/jellyfin") shouldBe "http://[2001:db8::10]/jellyfin"
    }

    @Test
    fun `a broken bracket is no address`() {
        serverAddress("[fe80::1") shouldBe null
        serverAddress("http://[]:8096") shouldBe null
        serverAddress("[fe80::1]8096") shouldBe null
    }

    @Test
    fun `a space inside is no address`() {
        serverAddress("http://my server") shouldBe null
    }

    @Test
    fun `a host with or without a scheme is valid - a bare scheme or a broken address isn't`() {
        isValidServerAddress("music.example.com") shouldBe true
        isValidServerAddress("192.168.1.10:8096") shouldBe true
        isValidServerAddress("https://music.example.com/jellyfin") shouldBe true
        isValidServerAddress("http://") shouldBe false
        isValidServerAddress("https:///") shouldBe false
        isValidServerAddress("[fe80::1") shouldBe false
        isValidServerAddress("my server") shouldBe false
    }

    private fun plex(typed: String): Any = plexServerAddress(typed).let { (it as? PlexAddressResult.Valid)?.address ?: (it as PlexAddressResult.Rejected).error }

    @Test
    fun `a bare local address gets http and the Plex port`() {
        plex("192.168.1.20") shouldBe "http://192.168.1.20:32400"
        plex("nas.local") shouldBe "http://nas.local:32400"
        plex("fd12:3456::1") shouldBe "http://[fd12:3456::1]:32400"
    }

    @Test
    fun `an address with a port keeps it`() {
        plex("192.168.1.20:8443") shouldBe "http://192.168.1.20:8443"
        plex("[fe80::1]:32401") shouldBe "http://[fe80::1]:32401"
    }

    @Test
    fun `a bare public address gets https and the Plex port`() {
        plex("plex.example.com") shouldBe "https://plex.example.com:32400"
    }

    @Test
    fun `an explicit https without a port is left on 443`() {
        plex("https://plex.example.com") shouldBe "https://plex.example.com"
        plex("https://192.168.1.20") shouldBe "https://192.168.1.20"
    }

    @Test
    fun `an explicit http to a local address gets the Plex port`() {
        plex("http://192.168.1.20") shouldBe "http://192.168.1.20:32400"
    }

    @Test
    fun `http to a public address is refused as unencrypted`() {
        plex("http://plex.example.com") shouldBe PlexAddressError.Unencrypted
        plex("http://203.0.113.9:32400") shouldBe PlexAddressError.Unencrypted
    }

    @Test
    fun `a query - fragment or userinfo is invalid - never read as part of the host`() {
        listOf("1.2.3.4#.local", "plex.example.com?x.local", "http://1.2.3.4/#.local", "x.local@1.2.3.4", "user:pw@192.168.1.2").forEach {
            plex(it) shouldBe PlexAddressError.Invalid
        }
    }

    @Test
    fun `the host ends at a query or fragment`() {
        isLocalAddress("http://1.2.3.4#.local") shouldBe false
        isLocalAddress("plex.example.com?x.local") shouldBe false
        isLocalAddress("http://192.168.1.2?x=1") shouldBe true
    }

    @Test
    fun `a host an HTTP client would read differently is invalid and never local`() {
        listOf(
            "1.2.3.4\\.local",
            "1.2.3.4\\@x.local",
            "8%2e8%2e8%2e8",
            "plex%2eexample%2ecom",
            "plex。example。com",
            "8．8．8．8",
            "2130706433",
            "0x08080808",
            "0x8.8.8.8",
            "010.0.0.1",
            "172.016.0.1",
        ).forEach {
            plex(it) shouldBe PlexAddressError.Invalid
            plex("http://$it") shouldBe PlexAddressError.Invalid
            isLocalAddress(it) shouldBe false
        }
    }

    @Test
    fun `plain names and canonical addresses stay valid`() {
        isLocalAddress("nas") shouldBe true
        isLocalAddress("my-nas.local") shouldBe true
        isLocalAddress("192.168.1.20") shouldBe true
        isLocalAddress("[fe80::1%25eth0]") shouldBe true
        plex("10.0.0.1") shouldBe "http://10.0.0.1:32400"
        plex("plex.example.com") shouldBe "https://plex.example.com:32400"
    }

    @Test
    fun `an unusable address is invalid`() {
        listOf("", "http://", "ftp://192.168.1.20", "192.168.1.20:", "192.168.1.20:abc", "192.168.1.20:70000", "my server").forEach {
            plex(it) shouldBe PlexAddressError.Invalid
        }
    }

    @Test
    fun `private link-local and CGNAT addresses are local with or without scheme and port`() {
        listOf(
            "192.168.1.20", "http://192.168.1.20:8096", "https://10.0.0.5/jellyfin", "172.16.0.1", "172.31.255.255",
            "169.254.1.1", "100.64.0.1", "100.127.255.255", "[fe80::1]:8096", "fd12:3456::1",
        ).forEach { isLocalAddress(it) shouldBe true }
    }

    @Test
    fun `public addresses are not local`() {
        listOf(
            "8.8.8.8",
            "https://music.example.com",
            "172.15.0.1",
            "172.32.0.1",
            "100.128.0.1",
            "192.169.1.1",
            "[2001:db8::1]",
            "http://203.0.113.9:8096",
        ).forEach { isLocalAddress(it) shouldBe false }
    }

    @Test
    fun `local names are local`() {
        listOf("nas.local", "http://jellyfin:8096", "media.home.arpa", "box.lan", "nas.internal", "NAS", "nas.").forEach {
            isLocalAddress(it) shouldBe true
        }
    }

    @Test
    fun `blank or malformed input is not local`() {
        listOf("", "  ", "http://", "not an address", ".", "http://.", "http://:8096").forEach { isLocalAddress(it) shouldBe false }
    }

    @Test
    fun `loopback is not local`() {
        listOf("localhost", "http://localhost:8096", "127.0.0.1", "127.255.0.1", "::1", "[::1]:8096", "::ffff:127.0.0.1").forEach {
            isLocalAddress(it) shouldBe false
        }
    }

    @Test
    fun `a plex direct name connects to the address it spells out`() {
        connectsToLocalNetwork("https://192-168-1-2.0123abc.plex.direct:32400") shouldBe true
        connectsToLocalNetwork("https://8-8-8-8.0123abc.plex.direct:32400") shouldBe false
        connectsToLocalNetwork("https://192-168-1-2.plex.example.com") shouldBe false
        connectsToLocalNetwork("http://nas:32400") shouldBe true
    }

    @Test
    fun `IPv4-mapped IPv6 addresses are judged by their IPv4 address`() {
        listOf("[::ffff:192.168.1.5]:8096", "::ffff:10.0.0.1", "[::ffff:c0a8:105]", "::ffff:a00:1").forEach { isLocalAddress(it) shouldBe true }
        listOf("[::ffff:8.8.8.8]", "::ffff:808:808", "::ffff:1:2:3").forEach { isLocalAddress(it) shouldBe false }
    }
}
