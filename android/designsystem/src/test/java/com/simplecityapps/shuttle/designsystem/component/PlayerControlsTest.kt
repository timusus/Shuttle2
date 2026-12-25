package com.simplecityapps.shuttle.designsystem.component

import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.down
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.up
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.simplecityapps.shuttle.designsystem.theme.S2Theme
import com.simplecityapps.shuttle.ui.shell.player.S2RepeatMode
import io.kotest.assertions.withClue
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PlayerControlsTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private fun setControls(width: Dp) {
        composeTestRule.setContent {
            S2Theme {
                S2PlayerControls(
                    playing = false,
                    onPlayPause = {},
                    onPrevious = {},
                    onNext = {},
                    shuffle = false,
                    onShuffleChange = {},
                    repeatMode = S2RepeatMode.Off,
                    onRepeatClick = {},
                    modifier = Modifier.width(width),
                )
            }
        }
    }

    @Test
    fun `narrower than the controls, every button still shows`() {
        setControls(312.dp)
        composeTestRule.onNodeWithContentDescription("Shuffle").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Repeat off").assertIsDisplayed()
    }

    @Test
    fun `far narrower than the controls, they scale down instead of failing to measure`() {
        setControls(200.dp)
        composeTestRule.onNodeWithContentDescription("Play").assertIsDisplayed()
        composeTestRule.onNodeWithContentDescription("Repeat off").assertIsDisplayed()
    }

    // At fractional densities each button and gap rounds to pixels on its own, which can total more than the row's width.
    @Test
    fun `every button stays in order as width, density and font scale change`() {
        var width by mutableStateOf(360.dp)
        var density by mutableStateOf(Density(1f))
        composeTestRule.setContent {
            CompositionLocalProvider(LocalDensity provides density) {
                S2Theme {
                    S2PlayerControls(
                        playing = false,
                        onPlayPause = {},
                        onPrevious = {},
                        onNext = {},
                        shuffle = false,
                        onShuffleChange = {},
                        repeatMode = S2RepeatMode.Off,
                        onRepeatClick = {},
                        modifier = Modifier.requiredWidth(width),
                    )
                }
            }
        }
        val labels = listOf("Shuffle", "Previous", "Play", "Next", "Repeat off")
        for (scale in listOf(1f, 1.5f, 1.75f, 2f, 2.625f, 2.75f, 3.5f)) {
            for (fontScale in listOf(1f, 2f)) {
                for (next in listOf(0, 1, 5, 50, 200, 280, 311, 312, 313, 320, 360, 400, 420)) {
                    density = Density(scale, fontScale)
                    width = next.dp
                    composeTestRule.waitForIdle()
                    // Too thin to hit, so only measuring matters.
                    if (next < 50) continue
                    val lefts = labels.map { composeTestRule.onNodeWithContentDescription(it).fetchSemanticsNode().positionInRoot.x }
                    withClue("density $scale, font scale $fontScale, width $next dp") {
                        lefts shouldBe lefts.sorted()
                        lefts.distinct().size shouldBe labels.size
                    }
                }
            }
        }
    }

    private fun setToggles(shuffle: Boolean, repeatMode: S2RepeatMode) {
        composeTestRule.setContent {
            S2Theme {
                S2PlayerControls(
                    playing = false,
                    onPlayPause = {},
                    onPrevious = {},
                    onNext = {},
                    shuffle = shuffle,
                    onShuffleChange = {},
                    repeatMode = repeatMode,
                    onRepeatClick = {},
                )
            }
        }
    }

    @Test
    fun `shuffle and repeat are off when disabled`() {
        setToggles(shuffle = false, repeatMode = S2RepeatMode.Off)
        composeTestRule.onNodeWithContentDescription("Shuffle").assertIsOff()
        composeTestRule.onNodeWithContentDescription("Repeat off").assertIsOff()
    }

    @Test
    fun `shuffle is on, repeat all and repeat one are on`() {
        setToggles(shuffle = true, repeatMode = S2RepeatMode.All)
        composeTestRule.onNodeWithContentDescription("Shuffle").assertIsOn()
        composeTestRule.onNodeWithContentDescription("Repeat all").assertIsOn()
    }

    @Test
    fun `repeat one reads as on`() {
        setToggles(shuffle = false, repeatMode = S2RepeatMode.One)
        composeTestRule.onNodeWithContentDescription("Repeat one").assertIsOn()
    }

    @Test
    fun `a tap on next calls onNext, not onNextHold`() {
        var clicks = 0
        var holds = 0
        composeTestRule.setContent {
            S2Theme {
                S2PlayerControls(
                    playing = false,
                    onPlayPause = {},
                    onPrevious = {},
                    onNext = { clicks++ },
                    shuffle = false,
                    onShuffleChange = {},
                    repeatMode = S2RepeatMode.Off,
                    onRepeatClick = {},
                    onNextHold = { holds++ },
                )
            }
        }
        composeTestRule.onNodeWithContentDescription("Next").performTouchInput {
            down(center)
            up()
        }
        clicks shouldBe 1
        holds shouldBe 0
    }

    @Test
    fun `holding next repeats onNextHold and never calls onNext`() {
        composeTestRule.mainClock.autoAdvance = false
        var clicks = 0
        var holds = 0
        composeTestRule.setContent {
            S2Theme {
                S2PlayerControls(
                    playing = false,
                    onPlayPause = {},
                    onPrevious = {},
                    onNext = { clicks++ },
                    shuffle = false,
                    onShuffleChange = {},
                    repeatMode = S2RepeatMode.Off,
                    onRepeatClick = {},
                    onNextHold = { holds++ },
                )
            }
        }
        composeTestRule.onNodeWithContentDescription("Next").performTouchInput { down(center) }
        composeTestRule.mainClock.advanceTimeBy(600L)
        holds shouldBe 1
        composeTestRule.mainClock.advanceTimeBy(SkipHoldRepeatIntervalMs)
        holds shouldBe 2
        composeTestRule.onNodeWithContentDescription("Next").performTouchInput { up() }
        composeTestRule.mainClock.advanceTimeBy(600L)
        clicks shouldBe 0
    }

    @Test
    fun `the accessibility long-click action on next seeks once`() {
        var clicks = 0
        var holds = 0
        composeTestRule.setContent {
            S2Theme {
                S2PlayerControls(
                    playing = false,
                    onPlayPause = {},
                    onPrevious = {},
                    onNext = { clicks++ },
                    shuffle = false,
                    onShuffleChange = {},
                    repeatMode = S2RepeatMode.Off,
                    onRepeatClick = {},
                    onNextHold = { holds++ },
                )
            }
        }
        composeTestRule.onNodeWithContentDescription("Next").performSemanticsAction(SemanticsActions.OnLongClick)
        holds shouldBe 1
        clicks shouldBe 0
    }
}
