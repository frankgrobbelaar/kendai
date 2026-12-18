package io.github.frankgrobbelaar.kendai.ui.kit

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What TalkBack and large text need of the kit's parts, which every screen is built from. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class AccessibilityTest {
    @get:Rule val compose = createComposeRule()

    private val heading = SemanticsMatcher.keyIsDefined(SemanticsProperties.Heading)

    @Test
    fun `a section, a bar's title and an empty page's title are headings`() {
        compose.setContent {
            KendaiTheme {
                KendaiTopBar(title = "Settings")
                Overline("Reading")
                EmptyState(KendaiIcons.Library, title = "Nothing here", body = "Add a folder.")
            }
        }

        compose.onNodeWithText("Settings").assert(heading)
        compose.onNodeWithText("READING").assert(heading)
        compose.onNodeWithText("Nothing here").assert(heading)
    }

    @Test
    fun `a chip and a segmented choice say whether they're chosen`() {
        compose.setContent {
            KendaiTheme {
                Chips(count = 2, label = { "Chip $it" }, selected = 0, onSelect = {})
                Segmented(count = 2, label = { "Seg $it" }, selected = 1, onSelect = {})
            }
        }

        compose.onNodeWithText("Chip 0").assertIsSelected()
        compose.onNodeWithText("Chip 1").assertIsNotSelected()
        compose.onNodeWithText("Seg 1").assertIsSelected()
        compose
            .onNodeWithText("Seg 0")
            .assertIsNotSelected()
            .assert(SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.RadioButton))
    }
}
