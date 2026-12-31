package com.simplecityapps.shuttle.ui.shell.player

import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LoadFailureMessageTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `tapping the missing file message rescans rather than opening Sources`() {
        val taps = mutableListOf<String>()
        composeRule.setContent {
            LoadFailureMessage(LoadFailure.FileMissing, onOpenSources = { taps += "sources" }, onRescan = { taps += "rescan" })
        }

        composeRule.onNodeWithText("This song's file is missing. Tap to rescan").performClick()

        taps shouldBe listOf("rescan")
    }

    @Test
    fun `while rescanning the message says so and can't be tapped`() {
        composeRule.setContent {
            LoadFailureMessage(LoadFailure.Rescanning, onOpenSources = {}, onRescan = {})
        }

        composeRule.onNodeWithText("Rescanning your music…").assertHasNoClickAction()
    }
}
