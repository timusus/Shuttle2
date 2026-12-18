package com.simplecityapps.shuttle.designsystem.component

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.simplecityapps.shuttle.designsystem.theme.S2Theme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h800dp-mdpi")
class SongRowLargeTextTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private val longTitle = "Chlorophyll Lounge Session With Extra Words"

    private fun setRow(fontScale: Float) {
        composeTestRule.setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f, fontScale)) {
                S2Theme {
                    SongRow(title = longTitle, subtitle = "Juniper Static", onClick = {}, duration = "3:42", modifier = Modifier.width(360.dp))
                }
            }
        }
    }

    @Test
    fun `at large text the title wraps and the duration joins the subtitle`() {
        setRow(fontScale = 2f)

        composeTestRule.onNodeWithText("3:42 · Juniper Static", useUnmergedTree = true).assertIsDisplayed()
        val title = composeTestRule.onNodeWithText(longTitle, useUnmergedTree = true).fetchSemanticsNode().size.height
        val subtitle = composeTestRule.onNodeWithText("3:42 · Juniper Static", useUnmergedTree = true).fetchSemanticsNode().size.height
        assertTrue("title ($title px) should be taller than one subtitle line ($subtitle px)", title > subtitle * 3 / 2)
    }

    @Test
    fun `at default text the duration stays at the end of the row`() {
        setRow(fontScale = 1f)

        composeTestRule.onNodeWithText("3:42", useUnmergedTree = true).assertIsDisplayed()
        composeTestRule.onNodeWithText("Juniper Static", useUnmergedTree = true).assertIsDisplayed()
    }
}
