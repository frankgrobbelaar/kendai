package io.github.frankgrobbelaar.kendai.ui

import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.frankgrobbelaar.kendai.ReadingDefaults
import io.github.frankgrobbelaar.kendai.ReadingKind
import io.github.frankgrobbelaar.kendai.ui.settings.LookActions
import io.github.frankgrobbelaar.kendai.ui.settings.ReadingDefaultsScreen
import io.github.frankgrobbelaar.kendai.ui.settings.ReadingDefaultsUiState
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class ReadingDefaultsScreenTest {
    @get:Rule val compose = createComposeRule()

    private val asked = mutableListOf<String>()

    private fun show(state: ReadingDefaultsUiState) {
        compose.setContent {
            KendaiTheme {
                ReadingDefaultsScreen(
                    state = state,
                    onBack = { asked += "back" },
                    onScrolling = { kind, scroll -> asked += "$kind scroll $scroll" },
                    onVolumeTurnsPages = { asked += "volume $it" },
                    onScreenOn = { kind, on -> asked += "$kind screen on $on" },
                    lookActions =
                        LookActions(
                            setTheme = { asked += "theme $it" },
                            setFont = { asked += "font $it" },
                            stepSize = { asked += "size $it" },
                            setSpacing = { asked += "spacing $it" },
                            setMargins = { asked += "margins $it" },
                            setJustify = { asked += "justify $it" },
                        ),
                )
            }
        }
    }

    @Test
    fun `books turn pages and PDFs scroll, and each one's menu changes that`() {
        show(ReadingDefaultsUiState())

        compose.onNode(hasText("Books") and hasText("Pages")).performClick()
        compose.onNode(hasText("Scrolling") and hasAnyAncestor(isPopup())).performClick()
        compose.onNode(hasText("PDFs") and hasText("Scrolling")).performClick()
        compose.onNode(hasText("Pages") and hasAnyAncestor(isPopup())).performClick()

        assertEquals(listOf("Books scroll true", "Pdfs scroll false"), asked)
    }

    @Test
    fun `the look set here, theme, font, size, spacing, margins and justifying, is every book's`() {
        show(ReadingDefaultsUiState())

        compose.onNodeWithText("Sepia").performClick()
        compose.onNodeWithContentDescription("Font, Literata").performClick()
        compose
            .onNode(hasText("Atkinson Hyperlegible") and hasAnyAncestor(isPopup()))
            .performClick()
        compose.onNodeWithContentDescription("Larger text").performClick()
        compose.onNodeWithContentDescription("Loose").performClick()
        compose.onNodeWithContentDescription("Wide").performClick()
        compose.onNodeWithText("Justify text").assertIsOn().performClick()

        assertEquals(
            listOf(
                "theme Sepia",
                "font AtkinsonHyperlegible",
                "size 1",
                "spacing Loose",
                "margins Wide",
                "justify false",
            ),
            asked,
        )
    }

    @Test
    fun `in e-ink mode, which is black on white, there are no themes to choose`() {
        show(ReadingDefaultsUiState(einkOn = true))

        compose.onNodeWithText("Sepia").assertDoesNotExist()
        compose.onNodeWithContentDescription("Font, Literata").assertExists()
    }

    @Test
    fun `the volume keys turn pages until they're switched off`() {
        show(ReadingDefaultsUiState())

        compose.onNodeWithText("Volume keys turn pages").assertIsOn().performClick()

        assertEquals(listOf("volume false"), asked)
    }

    @Test
    fun `keeping the screen on says for which kinds, and its sheet switches each`() {
        // Guides keep it on to start with, as they're read beside a game.
        show(ReadingDefaultsUiState())
        compose.onNodeWithText("Guides only").assertExists()

        compose.onNodeWithText("Keep the screen on").performClick()
        compose.onNodeWithText("Comics").performClick()

        assertEquals(listOf("Comics screen on true"), asked)
    }

    @Test
    fun `with no kind keeping the screen on, it's off`() {
        show(ReadingDefaultsUiState(ReadingDefaults(screenOn = emptySet())))
        compose.onNodeWithText("Off").assertExists()
    }

    @Test
    fun `the one kind that keeps the screen on is named alone`() {
        show(ReadingDefaultsUiState(ReadingDefaults(screenOn = setOf(ReadingKind.Pdfs))))
        compose.onNodeWithText("PDFs only").assertExists()
    }

    @Test
    fun `two kinds that keep the screen on are named together`() {
        val both = ReadingDefaults(screenOn = setOf(ReadingKind.Pdfs, ReadingKind.Books))
        show(ReadingDefaultsUiState(both))
        compose.onNodeWithText("Books · PDFs").assertExists()
    }

    @Test
    fun `in e-ink mode every book turns pages, so there's no scrolling to choose`() {
        show(ReadingDefaultsUiState(einkOn = true))

        compose.onNode(hasText("Books") and hasText("Pages")).assertDoesNotExist()
        compose.onNodeWithText("Volume keys turn pages").assertExists()
    }
}
