package io.github.frankgrobbelaar.kendai.ui.convert

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.frankgrobbelaar.kendai.convert.TextEncoding
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import kotlinx.collections.immutable.persistentListOf
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Convert to UTF-8's screen: the preview, the encodings to choose from, and the button. */
@RunWith(RobolectricTestRunner::class)
class ConvertGuideScreenTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `the screen previews the guide, and converts it as it's written in`() {
        val chosen = mutableListOf<TextEncoding>()
        var starts = 0
        compose.setContent {
            KendaiTheme {
                ConvertGuideScreen(
                    state =
                        ConvertGuideUiState(
                            title = "Walkthrough",
                            reading =
                                GuideReading.Choosing(
                                    persistentListOf(TextEncoding.ShiftJis, TextEncoding.EucKr),
                                    TextEncoding.ShiftJis,
                                    persistentListOf("ゲームの攻略ガイドです。"),
                                ),
                        ),
                    onChoose = { chosen += it },
                    onStart = { starts++ },
                    onClose = {},
                )
            }
        }

        compose.onNodeWithText("ゲームの攻略ガイドです。").assertExists()
        compose.onNodeWithText("WRITTEN IN").assertExists()
        compose.onNodeWithText("Japanese · Shift-JIS").assertExists()
        compose.onNodeWithText("Korean · EUC-KR").performClick()
        compose.onNode(hasText("Convert to UTF-8") and hasClickAction()).performClick()

        assertEquals(listOf(TextEncoding.EucKr), chosen)
        assertEquals(1, starts)
    }

    @Test
    fun `a guide being read says so, a moment after`() {
        compose.mainClock.autoAdvance = false
        compose.setContent {
            KendaiTheme {
                ConvertGuideScreen(
                    state = ConvertGuideUiState("Notes"),
                    onChoose = {},
                    onStart = {},
                    onClose = {},
                )
            }
        }

        compose.onNodeWithText("Opening the guide…").assertDoesNotExist()
        compose.mainClock.advanceTimeBy(1_000)
        compose.onNodeWithText("Opening the guide…").assertExists()
    }

    @Test
    fun `a guide in UTF-8 already says so, rather than offer to convert it`() {
        compose.setContent {
            KendaiTheme {
                ConvertGuideScreen(
                    state = ConvertGuideUiState("Notes", reading = GuideReading.Utf8),
                    onChoose = {},
                    onStart = {},
                    onClose = {},
                )
            }
        }

        compose.onNodeWithText("This guide is UTF-8 already").assertExists()
        compose.onNode(hasText("Convert to UTF-8") and hasClickAction()).assertDoesNotExist()
    }
}
