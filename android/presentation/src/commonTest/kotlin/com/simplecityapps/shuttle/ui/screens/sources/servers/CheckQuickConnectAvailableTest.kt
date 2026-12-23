package com.simplecityapps.shuttle.ui.screens.sources.servers

import com.simplecityapps.fakes.FakeQuickConnectAuthentication
import com.simplecityapps.shuttle.model.MediaProviderType
import io.kotest.matchers.shouldBe
import kotlin.test.Test
import kotlinx.coroutines.test.runTest

class CheckQuickConnectAvailableTest {
    private val jellyfin = FakeQuickConnectAuthentication()
    private val check = CheckQuickConnectAvailable(mapOf(MediaProviderType.Jellyfin to jellyfin))

    private suspend fun available(type: MediaProviderType, typed: String) = check(type, typed) {}

    @Test
    fun `reports what the server says`() = runTest {
        jellyfin.enabled = true
        available(MediaProviderType.Jellyfin, "http://server") shouldBe true

        jellyfin.enabled = false
        available(MediaProviderType.Jellyfin, "http://server") shouldBe false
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
    fun `a type with no Quick Connect binding is false - without asking the server`() = runTest {
        available(MediaProviderType.Plex, "http://server") shouldBe false
    }

    @Test
    fun `a check that throws is treated as unavailable`() = runTest {
        jellyfin.enabledCheckThrows = IllegalArgumentException("malformed address")

        available(MediaProviderType.Jellyfin, "not a url") shouldBe false
    }
}
