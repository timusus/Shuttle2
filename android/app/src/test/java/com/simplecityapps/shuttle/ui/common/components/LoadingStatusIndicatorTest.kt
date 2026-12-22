package com.simplecityapps.shuttle.ui.common.components

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import com.simplecityapps.shuttle.designsystem.theme.S2Theme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LoadingStatusIndicatorTest {
    @get:Rule
    val rule = createComposeRule()

    @Test
    fun `the error icon is described from resources`() {
        rule.setContent { S2Theme { LoadingStatusIndicator(CircularLoadingState.Error("Something went wrong")) } }

        rule.onNodeWithContentDescription("Error").assertIsDisplayed()
    }
}
