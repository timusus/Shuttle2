package com.simplecityapps.shuttle.ui.screens.sources.servers

import com.simplecityapps.fakes.FakeLocalNetworkAccess
import com.simplecityapps.fakes.FakeMediaSources
import com.simplecityapps.fakes.FakeServerAuthentication
import com.simplecityapps.mediaprovider.server.SavedServerLogin
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import com.simplecityapps.shuttle.settings.SettingsStore
import com.simplecityapps.shuttle.ui.screens.sources.SourcesSettings
import io.kotest.matchers.shouldBe
import kotlin.test.Test

class TakeLocalNetworkPromptTest {
    private val network = FakeLocalNetworkAccess(enforced = true)
    private val server = FakeServerAuthentication(SavedServerLogin(address = "http://192.168.1.2:8096"))
    private val mediaSources = FakeMediaSources(MediaProviderType.Shuttle, MediaProviderType.Jellyfin)
    private val settings = SourcesSettings(SettingsStore(InMemoryKeyValueStore()))
    private val takePrompt = TakeLocalNetworkPrompt(mediaSources, ServerNeedsLocalNetwork(mapOf(MediaProviderType.Jellyfin to server), network), settings)

    @Test
    fun `asks for a configured LAN server`() {
        takePrompt() shouldBe true
    }

    @Test
    fun `asks only once`() {
        takePrompt()

        takePrompt() shouldBe false
    }

    @Test
    fun `does not ask where the permission is not enforced`() {
        network.enforced = false

        takePrompt() shouldBe false
    }

    @Test
    fun `does not ask once granted`() {
        network.granted = true

        takePrompt() shouldBe false
    }

    @Test
    fun `does not ask for a remote server`() {
        server.saved = SavedServerLogin(address = "https://music.example.com")

        takePrompt() shouldBe false
    }

    @Test
    fun `does not ask for a server that is not configured`() {
        mediaSources.disable(MediaProviderType.Jellyfin)

        takePrompt() shouldBe false
    }

    @Test
    fun `an ask that was not needed yet is still owed`() {
        mediaSources.disable(MediaProviderType.Jellyfin)
        takePrompt()

        mediaSources.enable(MediaProviderType.Jellyfin)

        takePrompt() shouldBe true
    }
}
