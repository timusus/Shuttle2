package com.simplecityapps.shuttle.ui.screens.sources.servers

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.simplecityapps.fakes.FakeLocalNetworkAccess
import com.simplecityapps.fakes.FakePinAuthentication
import com.simplecityapps.fakes.FakeQuickConnectAuthentication
import com.simplecityapps.fakes.FakeServerAuthentication
import com.simplecityapps.fakes.FakeServerDiscovery
import com.simplecityapps.fakes.FakeServerProbe
import com.simplecityapps.fakes.FakeSongDownloader
import com.simplecityapps.fakes.RecordingAnalytics
import com.simplecityapps.mediaprovider.server.SavedServerLogin
import com.simplecityapps.mediaprovider.server.ServerLogin
import com.simplecityapps.shuttle.analytics.MonetisationAnalytics
import com.simplecityapps.shuttle.analytics.SignInFailureClassifier
import com.simplecityapps.shuttle.analytics.SignInFailureReason
import com.simplecityapps.shuttle.di.AppViewModelFactory
import com.simplecityapps.shuttle.entitlement.ObserveServerStreamingNeedsPro
import com.simplecityapps.shuttle.model.MediaProviderType
import com.simplecityapps.shuttle.persistence.InMemoryKeyValueStore
import com.simplecityapps.shuttle.persistence.SecurePreferenceManager
import com.simplecityapps.shuttle.server.ServerConnectionStore
import dev.zacsweers.metrox.viewmodel.LocalMetroViewModelFactory
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ServerSignInRouteTest {
    @get:Rule
    val rule = createComposeRule()

    private val jellyfin = FakeServerAuthentication(SavedServerLogin("http://server:8096", "sam", "secret"))
    private val emby = FakeServerAuthentication(SavedServerLogin("http://old:8096", "alex", "stale"))

    private fun signInViewModel(type: MediaProviderType): ServerSignInViewModel {
        val servers = mapOf(MediaProviderType.Jellyfin to jellyfin, MediaProviderType.Emby to emby)
        // Every address answers as Emby
        val probes = servers.keys.associateWith { FakeServerProbe(MediaProviderType.Emby) }
        val quickConnects = mapOf(MediaProviderType.Jellyfin to FakeQuickConnectAuthentication())
        val pins = mapOf(MediaProviderType.Plex to FakePinAuthentication())
        val monetisation = MonetisationAnalytics(RecordingAnalytics())
        val classifyFailure = SignInFailureClassifier { SignInFailureReason.Other }
        val connections = ServerConnectionStore(SecurePreferenceManager(InMemoryKeyValueStore()))
        return ServerSignInViewModel(
            type,
            ReadServerLogin(servers),
            SignInToServer(servers, monetisation, classifyFailure),
            servers,
            ObserveServerStreamingNeedsPro { MutableStateFlow(false) },
            CheckQuickConnectAvailable(quickConnects),
            SignInWithQuickConnect(quickConnects, monetisation, classifyFailure),
            SignInWithPin(pins, monetisation, classifyFailure),
            ConnectToAccountServer(pins, monetisation, classifyFailure),
            ConnectToTypedAddress(pins, monetisation),
            FindServerAddress(probes, monetisation),
            FakeSongDownloader(),
            FakeServerDiscovery(),
            FakeLocalNetworkAccess(),
            PrepareServerConnection(connections),
            connections,
        )
    }

    @Test
    fun `switching server type keeps the address and login over the saved ones`() {
        val factory = object : ServerSignInViewModel.Factory {
            override fun create(type: MediaProviderType) = signInViewModel(type)
        }
        val viewModels = AppViewModelFactory(emptyMap(), emptyMap(), mapOf(ServerSignInViewModel.Factory::class to { factory }))
        rule.setContent {
            CompositionLocalProvider(LocalMetroViewModelFactory provides viewModels) {
                ServerSignInRoute(MediaProviderType.Jellyfin, onConnected = {}, onDismiss = {}) { uiState, actions -> ServerSignInForm(uiState, actions) }
            }
        }
        rule.onNodeWithText("Sign in").performClick()
        rule.onNodeWithText("Add as Emby").performClick()

        rule.onNodeWithText("http://server:8096").assertExists()
        rule.onNodeWithText("sam").assertExists()
        rule.onNodeWithText("Sign in").performClick()
        rule.waitForIdle()

        emby.authenticated shouldBe listOf(ServerLogin("http://server:8096", "sam", "secret"))
    }
}
