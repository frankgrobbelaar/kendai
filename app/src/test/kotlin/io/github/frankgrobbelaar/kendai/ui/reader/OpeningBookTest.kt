package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class OpeningBookTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `a book opening shows its title and Back at once, and how far it's got after a moment`() {
        var back = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            KendaiTheme {
                OpeningBook(title = "Starfall", progress = 0.4f, eink = false, onBack = { back++ })
            }
        }

        compose.onNodeWithText("Starfall").assertExists()
        compose.onNodeWithText("Getting ready…").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(GETTING_READY_MILLIS)
        // Said by a screen reader as it comes, without cutting in.
        compose
            .onNodeWithText("Getting ready…")
            .assert(
                SemanticsMatcher.expectValue(SemanticsProperties.LiveRegion, LiveRegionMode.Polite)
            )
        compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo(0.4f, 0f..1f))).assertExists()
        compose.onNodeWithContentDescription("Back").performClick()
        assertEquals(1, back)
    }

    @Test
    fun `a book whose opening can't say how far it's got shows it's getting ready`() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            KendaiTheme {
                OpeningBook(title = "Starfall", progress = null, eink = true, onBack = {})
            }
        }

        compose.mainClock.advanceTimeBy(GETTING_READY_MILLIS)

        compose.onNodeWithText("Getting ready…").assertExists()
        compose
            .onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.ProgressBarRangeInfo))
            .assertDoesNotExist()
    }

    @Test
    fun `the page under a book that's opening is hidden from screen readers until it's open`() {
        var opening by mutableStateOf<String?>("Starfall")
        compose.setContent {
            KendaiTheme {
                OpeningOver(opening, progress = null, eink = false, onBack = {}) {
                    Text("Call me Ishmael.")
                }
            }
        }

        compose.onNodeWithText("Starfall").assertExists()
        compose.onNodeWithText("Call me Ishmael.").assertDoesNotExist()
        opening = null
        compose.onNodeWithText("Starfall").assertDoesNotExist()
        compose.onNodeWithText("Call me Ishmael.").assertExists()
    }

    private companion object {
        /** A little past the moment a book that's still opening says it's getting ready. */
        const val GETTING_READY_MILLIS = 400L
    }
}
