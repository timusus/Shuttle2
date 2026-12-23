package com.simplecityapps.shuttle.ui.screens.sources.servers

import com.simplecityapps.fakes.FakeServerProbe
import com.simplecityapps.fakes.RecordingAnalytics
import com.simplecityapps.mediaprovider.server.ProbeVerdict
import com.simplecityapps.shuttle.analytics.MonetisationAnalytics
import com.simplecityapps.shuttle.analytics.SignInMethod
import com.simplecityapps.shuttle.model.MediaProviderType
import io.kotest.matchers.shouldBe
import kotlin.test.Test
import kotlinx.coroutines.test.runTest

class FindServerAddressTest {
    private val probe = FakeServerProbe(MediaProviderType.Jellyfin).apply { otherwise = ProbeVerdict.NoAnswer }
    private val analytics = RecordingAnalytics()
    private val find = FindServerAddress(mapOf(MediaProviderType.Jellyfin to probe), MonetisationAnalytics(analytics))
    private val prepared = mutableListOf<String>()

    private val jellyfin = ProbeVerdict.Found(MediaProviderType.Jellyfin, "Home", "10.9")
    private val emby = ProbeVerdict.Found(MediaProviderType.Emby, "Home", "4.8")

    private suspend fun find(typed: String = "nas") = find(MediaProviderType.Jellyfin, typed, SignInMethod.Password) { prepared += it }

    @Test
    fun `every candidate is prepared before any is probed`() = runTest {
        var preparedAtFirstProbe: List<String>? = null
        probe.onProbe = { if (preparedAtFirstProbe == null) preparedAtFirstProbe = prepared.toList() }

        find()

        preparedAtFirstProbe shouldBe listOf("https://nas:8920", "https://nas", "http://nas:8096", "http://nas")
    }

    @Test
    fun `the first candidate in order wins even when a later one answers sooner`() = runTest {
        probe.answers["https://nas"] = jellyfin
        probe.answers["http://nas:8096"] = jellyfin
        probe.delays["https://nas"] = 2_000

        find() shouldBe FindServerAddress.Result.Found("https://nas")
        analytics.events shouldBe emptyList()
    }

    @Test
    fun `probes still waiting are cancelled once an earlier candidate wins`() = runTest {
        probe.answers["https://nas"] = jellyfin
        probe.delays["https://nas:8920"] = 1_000
        probe.silent += listOf("http://nas:8096", "http://nas")

        find() shouldBe FindServerAddress.Result.Found("https://nas")

        probe.cancelled shouldBe listOf("http://nas:8096", "http://nas")
    }

    @Test
    fun `a matching server outranks an earlier answer of another kind`() = runTest {
        probe.answers["https://nas:8920"] = emby
        probe.answers["http://nas"] = jellyfin

        find() shouldBe FindServerAddress.Result.Found("http://nas")
    }

    @Test
    fun `with no match another server type is reported ahead of everything else`() = runTest {
        probe.answers["https://nas:8920"] = ProbeVerdict.TlsFailed("ab")
        probe.answers["https://nas"] = ProbeVerdict.NotAMediaServer
        probe.answers["http://nas"] = emby

        find() shouldBe FindServerAddress.Result.NotFound("http://nas", emby)
    }

    @Test
    fun `a refused certificate is reported ahead of a stranger and silence`() = runTest {
        probe.answers["https://nas"] = ProbeVerdict.NotAMediaServer
        probe.answers["http://nas:8096"] = ProbeVerdict.TlsFailed("ab")

        find() shouldBe FindServerAddress.Result.NotFound("http://nas:8096", ProbeVerdict.TlsFailed("ab"))
    }

    @Test
    fun `a stranger is reported ahead of silence`() = runTest {
        probe.answers["http://nas"] = ProbeVerdict.NotAMediaServer

        find() shouldBe FindServerAddress.Result.NotFound("http://nas", ProbeVerdict.NotAMediaServer)
    }

    @Test
    fun `a failure is recorded once at discovery with its reason`() = runTest {
        probe.answers["http://nas"] = emby

        find()

        analytics.events shouldBe listOf(
            RecordingAnalytics.Event(
                "sign_in_failed",
                mapOf("type" to "jellyfin", "method" to "password", "reason" to "wrong_server_type", "stage" to "discovery", "connection" to "remote_http"),
            ),
        )
    }
}
