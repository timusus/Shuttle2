package com.simplecityapps.shuttle.designsystem.component

import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import com.simplecityapps.shuttle.designsystem.theme.S2Theme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ChipRowTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    @Test
    fun `a selected chip past the edge of a narrow row scrolls into view`() {
        composeTestRule.setContent {
            S2Theme {
                S2ChipRow(modifier = Modifier.width(160.dp)) {
                    listOf("All", "Artists", "Albums", "Songs", "Genres").forEach { label ->
                        S2FilterChip(label = label, selected = label == "Genres", onClick = {})
                    }
                }
            }
        }
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Genres").assertIsDisplayed()
    }
}
