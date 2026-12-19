package com.simplecityapps.shuttle.designsystem.component

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import com.simplecityapps.shuttle.designsystem.theme.S2Theme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ProBadgeTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `the badge announces that the control needs Pro`() {
        composeTestRule.setContent { S2Theme { S2ProBadge() } }
        composeTestRule.onNodeWithContentDescription("Requires Shuttle Music Pro").assertIsDisplayed()
    }
}
