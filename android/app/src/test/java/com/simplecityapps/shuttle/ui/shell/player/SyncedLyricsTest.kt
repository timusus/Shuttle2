package com.simplecityapps.shuttle.ui.shell.player

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeDown
import com.simplecityapps.shuttle.ui.actions.LyricLine
import com.simplecityapps.shuttle.ui.actions.Lyrics
import com.simplecityapps.shuttle.ui.actions.LyricsSource
import com.simplecityapps.shuttle.ui.shell.AppShellRobot
import com.simplecityapps.shuttle.ui.shell.shellQueue
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.floats.shouldBeBetween
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp-xhdpi")
class SyncedLyricsTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<ComponentActivity>()

    private val robot = AppShellRobot(composeTestRule)

    // One line every ten seconds.
    private val lines = (1..40).map { LyricLine(it * 10_000L, "Line $it") }

    private fun openLyrics(positionMs: Long) {
        val lyrics = Lyrics(lines.joinToString("\n") { it.text }, LyricsSource.Online, lines)
        robot.setContent(
            queue = shellQueue("First song").copy(lyrics = lyrics),
            progress = PlayerProgress(positionMs, 500_000),
        )
        robot.tapMiniPlayer()
        robot.tapPanelButton(NowPlayingPanel.Lyrics)
    }

    private fun line(number: Int) = composeTestRule.onNodeWithText("Line $number")

    /** How far down the lyrics [number]'s line starts, as a share of their height. */
    private fun placeOf(number: Int): Float {
        val list = composeTestRule.onNodeWithTag(PlayerTestTags.LyricsPanel).fetchSemanticsNode().boundsInRoot
        return (line(number).fetchSemanticsNode().boundsInRoot.top - list.top) / list.height
    }

    private fun scrollBack() {
        composeTestRule.onNodeWithTag(PlayerTestTags.LyricsPanel).performTouchInput { swipeDown() }
        composeTestRule.waitForIdle()
    }

    @Test
    fun `the current line is selected and kept a third of the way down`() {
        openLyrics(positionMs = 205_000)

        line(20).assertIsSelected()
        line(19).assertIsNotSelected()
        placeOf(20).shouldBeBetween(0.28f, 0.38f, 0f)

        robot.setPosition(300_000)

        line(30).assertIsSelected()
        placeOf(30).shouldBeBetween(0.28f, 0.38f, 0f)
    }

    @Test
    fun `tapping a line plays from there`() {
        openLyrics(positionMs = 205_000)

        line(21).fetchSemanticsNode().config[SemanticsActions.OnClick].label shouldBe "Play from here"
        line(21).performClick()

        robot.calls shouldContain "seekTo(210000)"
    }

    @Test
    fun `scrolling stops following until a few seconds pass`() {
        openLyrics(positionMs = 205_000)

        scrollBack()
        robot.setPosition(350_000)

        line(35).assertIsNotDisplayed()

        composeTestRule.mainClock.advanceTimeBy(5_000)
        composeTestRule.waitForIdle()

        line(35).assertIsDisplayed()
    }

    @Test
    fun `tapping a line resumes following`() {
        openLyrics(positionMs = 205_000)

        scrollBack()
        // Whichever line the scroll left at the front.
        composeTestRule.onAllNodes(hasText("Line ", substring = true) and hasClickAction()).onFirst().performClick()
        robot.setPosition(350_000)

        line(35).assertIsDisplayed()
    }
}
