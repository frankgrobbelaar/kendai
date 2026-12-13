package io.github.frankgrobbelaar.kendai.ui.reader.pages

import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performTextInput
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class PasswordFormTest {
    @get:Rule val compose = createComposeRule()

    /** The passwords tried, and Back, in order. */
    private val asked = mutableListOf<String>()

    private fun show(wrong: Boolean = false, trying: Boolean = false) {
        compose.setContent {
            KendaiTheme {
                PasswordForm(
                    name = "Taxes.pdf",
                    wrong = wrong,
                    trying = trying,
                    onOpen = { asked += it },
                    onBack = { asked += "back" },
                )
            }
        }
    }

    @Test
    fun `a locked PDF asks for its password, and opens with the one typed`() {
        show()

        compose.onNodeWithText("This PDF is locked").assertIsDisplayed()
        compose
            .onNodeWithText("Taxes.pdf is locked with a password", substring = true)
            .assertExists()
        compose.onNodeWithText("Open").assertIsNotEnabled()
        compose.onNode(hasSetTextAction()).performTextInput("open sesame")
        compose.onNodeWithText("Open").assertIsEnabled().performClick()

        assertEquals(listOf("open sesame"), asked)
    }

    @Test
    fun `the keyboard's own key opens it too`() {
        show()

        compose.onNode(hasSetTextAction()).performTextInput("open sesame")
        compose.onNode(hasSetTextAction()).performImeAction()

        assertEquals(listOf("open sesame"), asked)
    }

    @Test
    fun `the field is known by its label, and the password can be shown as it's typed`() {
        show()
        val field = compose.onNode(hasSetTextAction())
        field.performTextInput("open sesame")
        field.assert(hasText("Password", substring = true))

        compose.onNodeWithContentDescription("Show password").assertIsOff().performClick()

        compose.onNodeWithContentDescription("Show password").assertIsOn()
        field.assert(hasText("open sesame"))
    }

    @Test
    fun `a wrong password says so, and nothing's tried again while one is being tried`() {
        show(wrong = true, trying = true)

        compose.onNodeWithText("That isn't its password", substring = true).assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextInput("open sesame")
        compose.onNodeWithText("Open").assertIsNotEnabled()
    }

    @Test
    fun `Back leaves the PDF`() {
        show()

        compose.onNodeWithText("Back").performClick()

        assertEquals(listOf("back"), asked)
    }

    @Test
    fun `the password typed isn't kept as the screen is made anew`() {
        val restoration = StateRestorationTester(compose)
        restoration.setContent {
            KendaiTheme {
                PasswordForm(
                    name = "Taxes.pdf",
                    wrong = false,
                    trying = false,
                    onOpen = { asked += it },
                    onBack = {},
                )
            }
        }
        compose.onNode(hasSetTextAction()).performTextInput("open sesame")

        restoration.emulateSavedInstanceStateRestore()

        compose.onNodeWithText("Open").assertIsNotEnabled()
    }
}
