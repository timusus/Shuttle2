package com.simplecityapps.shuttle.ui.screens.sources

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.simplecityapps.shuttle.designsystem.theme.S2Theme
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SourcesLocalNetworkTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `a server that needs the permission says so and opens app settings`() {
        var opened = false
        val state = SourcesScenarios.configured.copy(
            servers = SourcesScenarios.configured.servers.map { if (it.connected) it.copy(needsLocalNetwork = true) else it },
        )
        val actions = SourcesActions(onOpenThisDevice = {}, onServerClick = {}, onAddServer = {}, onOpenAppSettings = { opened = true }, onAllowAccess = {})
        composeTestRule.setContent { S2Theme { LazyColumn { sourcesContent(state, actions, now = SourcesScenarios.now) } } }

        composeTestRule.onNodeWithText("Shuttle needs the Nearby devices permission to reach this server.", substring = true).assertExists()
        composeTestRule.onNodeWithText("Settings").performClick()

        opened shouldBe true
    }
}
