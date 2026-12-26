package com.simplecityapps.shuttle.ui.screens.sources.servers

import com.simplecityapps.fakes.FakeQuickConnectAuthentication
import com.simplecityapps.shuttle.model.MediaProviderType
import io.kotest.matchers.shouldBe
import kotlin.test.Test
import kotlinx.coroutines.test.runTest

class CheckQuickConnectAvailableTest {
    private val jellyfin = FakeQuickConnectAuthentication()
    private val check = CheckQuickConnectAvailable(mapOf(MediaProviderType.Jellyfin to jellyfin))

    private suspend fun availability(type: MediaProviderType, typed: String) = check(type, typed) {}

    @Test
    fun `a server with Quick Connect switched on is available`() = runTest {
        jellyfin.enabled = true

        availability(MediaProviderType.Jellyfin, "http://server") shouldBe QuickConnectAvailability.Available
    }

    @Test
    fun `a server with Quick Connect switched off says so`() = runTest {
        jellyfin.enabled = false

        availability(MediaProviderType.Jellyfin, "http://server") shouldBe QuickConnectAvailability.TurnedOff
    }

    @Test
    fun `a server that gives no answer is told apart from one with it switched off`() = runTest {
        jellyfin.enabled = null

        availability(MediaProviderType.Jellyfin, "http://server") shouldBe QuickConnectAvailability.NoAnswer
    }

    @Test
    fun `every candidate is prepared before any is asked`() = runTest {
        val prepared = mutableListOf<String>()
        var preparedAtFirstCheck: List<String>? = null
        jellyfin.onEnabledCheck = { if (preparedAtFirstCheck == null) preparedAtFirstCheck = prepared.toList() }

        check(MediaProviderType.Jellyfin, "nas") { prepared += it }

        preparedAtFirstCheck shouldBe listOf("https://nas:8920", "https://nas", "http://nas:8096", "http://nas")
    }

    @Test
    fun `a type with no Quick Connect binding has nothing to report - without asking the server`() = runTest {
        availability(MediaProviderType.Plex, "http://server") shouldBe null
        jellyfin.enabledChecks shouldBe 0
    }

    @Test
    fun `a check that throws is no answer`() = runTest {
        jellyfin.enabledCheckThrows = IllegalArgumentException("malformed address")

        availability(MediaProviderType.Jellyfin, "not a url") shouldBe QuickConnectAvailability.NoAnswer
    }
}
