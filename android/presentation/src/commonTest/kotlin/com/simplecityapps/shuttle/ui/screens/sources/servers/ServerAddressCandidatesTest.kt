package com.simplecityapps.shuttle.ui.screens.sources.servers

import com.simplecityapps.shuttle.model.MediaProviderType.Emby
import com.simplecityapps.shuttle.model.MediaProviderType.Jellyfin
import com.simplecityapps.shuttle.model.MediaProviderType.Plex
import com.simplecityapps.shuttle.model.MediaProviderType.Subsonic
import io.kotest.matchers.shouldBe
import kotlin.test.Test

class ServerAddressCandidatesTest {
    @Test
    fun `a bare local host gets https then http with the type's port first`() {
        listOf(Jellyfin, Emby).forEach {
            serverAddressCandidates(it, "192.168.1.20") shouldBe listOf(
                "https://192.168.1.20:8920",
                "https://192.168.1.20",
                "http://192.168.1.20:8096",
                "http://192.168.1.20",
            )
        }
        serverAddressCandidates(Subsonic, "192.168.1.20") shouldBe listOf(
            "https://192.168.1.20:4533",
            "https://192.168.1.20",
            "http://192.168.1.20:4533",
            "http://192.168.1.20",
        )
    }

    @Test
    fun `a public host gets no http candidate`() {
        serverAddressCandidates(Jellyfin, "music.example.com") shouldBe listOf("https://music.example.com:8920", "https://music.example.com")
        serverAddressCandidates(Emby, "music.example.com") shouldBe listOf("https://music.example.com:8920", "https://music.example.com")
        serverAddressCandidates(Subsonic, "music.example.com") shouldBe listOf("https://music.example.com:4533", "https://music.example.com")
        serverAddressCandidates(Subsonic, "music.example.com:8080") shouldBe listOf("https://music.example.com:8080")
    }

    @Test
    fun `a typed port is kept on each scheme`() {
        serverAddressCandidates(Jellyfin, "nas:9000") shouldBe listOf("https://nas:9000", "http://nas:9000")
    }

    @Test
    fun `a typed scheme and port is the only candidate`() {
        serverAddressCandidates(Jellyfin, "http://192.168.1.20:8096/") shouldBe listOf("http://192.168.1.20:8096")
        serverAddressCandidates(Subsonic, "https://music.example.com:4040/navidrome") shouldBe listOf("https://music.example.com:4040/navidrome")
    }

    @Test
    fun `a typed scheme without a port keeps the scheme`() {
        serverAddressCandidates(Jellyfin, "https://music.example.com") shouldBe listOf("https://music.example.com:8920", "https://music.example.com")
        serverAddressCandidates(Jellyfin, "http://nas.local") shouldBe listOf("http://nas.local:8096", "http://nas.local")
    }

    @Test
    fun `typed http to a public host is left as it is`() {
        serverAddressCandidates(Jellyfin, "http://music.example.com") shouldBe listOf("http://music.example.com")
    }

    @Test
    fun `a path prefix is kept`() {
        serverAddressCandidates(Subsonic, "music.example.com/music/") shouldBe listOf("https://music.example.com:4533/music", "https://music.example.com/music")
    }

    @Test
    fun `IPv6 hosts are bracketed`() {
        serverAddressCandidates(Jellyfin, "fd00::5") shouldBe listOf("https://[fd00::5]:8920", "https://[fd00::5]", "http://[fd00::5]:8096", "http://[fd00::5]")
        serverAddressCandidates(Jellyfin, "[fd00::5]:8096") shouldBe listOf("https://[fd00::5]:8096", "http://[fd00::5]:8096")
    }

    @Test
    fun `Plex gets the single typed address`() {
        serverAddressCandidates(Plex, "192.168.1.20") shouldBe listOf("http://192.168.1.20")
    }

    @Test
    fun `nothing usable gives no candidates`() {
        serverAddressCandidates(Jellyfin, "http://") shouldBe emptyList()
        serverAddressCandidates(Jellyfin, "user@music.example.com") shouldBe emptyList()
    }
}
