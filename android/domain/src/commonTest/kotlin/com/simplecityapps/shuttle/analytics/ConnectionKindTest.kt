package com.simplecityapps.shuttle.analytics

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlin.test.Test

class ConnectionKindTest {
    @Test
    fun `private IPv4 ranges are local`() {
        listOf(
            "http://10.0.0.5:8096",
            "http://10.255.255.255",
            "http://172.16.0.1",
            "http://172.31.255.1",
            "http://192.168.1.20:32400",
            "http://127.0.0.1:8096",
            "http://169.254.10.10"
        ).forEach { connectionKind(it) shouldBe ConnectionKind.LocalHttp }
    }

    @Test
    fun `addresses just outside the private ranges are remote`() {
        listOf("http://172.15.0.1", "http://172.32.0.1", "http://192.169.1.1", "http://11.0.0.1", "http://8.8.8.8")
            .forEach { connectionKind(it) shouldBe ConnectionKind.RemoteHttp }
    }

    @Test
    fun `IPv6 loopback and unique local and link-local are local`() {
        listOf("http://[::1]:8096", "http://[fd12:3456::1]:8096", "http://[fc00::1]", "http://[fe80::1]:8096", "http://[febf::1]")
            .forEach { connectionKind(it) shouldBe ConnectionKind.LocalHttp }
        connectionKind("http://[fec0::1]") shouldBe ConnectionKind.RemoteHttp
        connectionKind("http://[2001:db8::1]") shouldBe ConnectionKind.RemoteHttp
    }

    @Test
    fun `local and localhost names are local - other names are remote`() {
        connectionKind("https://nas.local:8920") shouldBe ConnectionKind.LocalHttps
        connectionKind("http://localhost:8096") shouldBe ConnectionKind.LocalHttp
        connectionKind("https://music.example.com") shouldBe ConnectionKind.RemoteHttps
        connectionKind("http://music.example.com:8096") shouldBe ConnectionKind.RemoteHttp
    }

    @Test
    fun `a missing scheme counts as http - and a path or credentials don't matter`() {
        connectionKind("192.168.1.2:8096") shouldBe ConnectionKind.LocalHttp
        connectionKind("https://user:pw@192.168.1.2/jellyfin") shouldBe ConnectionKind.LocalHttps
    }

    @Test
    fun `an address with no host or a foreign scheme has no kind`() {
        connectionKind("").shouldBeNull()
        connectionKind("http://").shouldBeNull()
        connectionKind("http://[fe80::1").shouldBeNull()
        connectionKind("ftp://192.168.1.2").shouldBeNull()
    }
}
