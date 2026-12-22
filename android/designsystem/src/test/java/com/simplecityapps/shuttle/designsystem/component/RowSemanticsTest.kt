package com.simplecityapps.shuttle.designsystem.component

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.text.AnnotatedString
import com.simplecityapps.shuttle.designsystem.theme.S2Theme
import com.simplecityapps.shuttle.ui.shell.player.QueuePosition
import io.kotest.matchers.shouldBe
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class RowSemanticsTest {
    @get:Rule
    val rule = createComposeRule()

    private fun stateOf(text: String) = rule.onNodeWithText(text).fetchSemanticsNode().config.getOrNull(SemanticsProperties.StateDescription)

    private fun longClickLabelOf(text: String) = rule.onNodeWithText(text).fetchSemanticsNode().config.getOrNull(SemanticsActions.OnLongClick)?.label

    @Test
    fun `the current queue row says it is playing and the others do not`() {
        rule.setContent {
            S2Theme {
                QueueRow("Current", "Artist", onClick = {}, position = QueuePosition.Current)
                QueueRow("Upcoming", "Artist", onClick = {})
            }
        }

        stateOf("Current") shouldBe "Now playing"
        stateOf("Upcoming") shouldBe null
    }

    @Test
    fun `the playing song row says it is playing and the others do not`() {
        rule.setContent {
            S2Theme {
                SongRow("Playing", "Artist", onClick = {}, playing = true)
                SongRow("Other", "Artist", onClick = {})
            }
        }

        stateOf("Playing") shouldBe "Now playing"
        stateOf("Other") shouldBe null
    }

    @Test
    fun `a work header and a movement row label their long press`() {
        rule.setContent {
            S2Theme {
                WorkHeaderRow(title = "Sonata", detail = "Op. 10", meta = "24:10", credits = null, otherRecordings = null, onPlay = {}, onClick = {}, onLongClick = {})
                MovementRow(numeral = "I", name = "Allegro", duration = "8:02", onClick = {}, onLongClick = {})
            }
        }

        longClickLabelOf("Sonata") shouldBe "Show actions"
        longClickLabelOf("Allegro") shouldBe "Show actions"
    }

    @Test
    fun `the top search result labels its long press`() {
        rule.setContent {
            S2Theme {
                SearchTopResult(
                    kind = "Artist",
                    title = AnnotatedString("Nightjar"),
                    subtitle = null,
                    playLabel = "Play",
                    playDescription = "Play Nightjar",
                    onClick = {},
                    onPlay = {},
                    onLongClick = {},
                    artwork = {},
                )
            }
        }

        longClickLabelOf("Nightjar") shouldBe "Show actions"
    }
}
