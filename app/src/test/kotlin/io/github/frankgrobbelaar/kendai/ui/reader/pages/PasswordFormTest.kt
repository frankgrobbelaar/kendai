package io.github.frankgrobbelaar.kendai.ui.reader.pages

import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsProperties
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
import androidx.core.view.ViewCompat
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

    private lateinit var view: View

    private fun show(
        wrong: Boolean = false,
        trying: Boolean = false,
        purpose: PasswordFor = PasswordFor.Reading,
    ) {
        compose.setContent {
            view = LocalView.current
            KendaiTheme {
                PasswordForm(
                    name = "Taxes.pdf",
                    wrong = wrong,
                    trying = trying,
                    onOpen = { asked += it },
                    onBack = { asked += "back" },
                    purpose = purpose,
                )
            }
        }
    }

    @Test
    fun `a locked PDF to convert asks for its password to convert it`() {
        show(purpose = PasswordFor.Converting)

        compose
            .onNodeWithText("Taxes.pdf is locked with a password. Type it to convert the PDF.")
            .assertIsDisplayed()
        compose.onNode(hasSetTextAction()).performTextInput("open sesame")
        compose.onNodeWithText("Convert").assertIsEnabled().performClick()

        assertEquals(listOf("open sesame"), asked)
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
    fun `the password isn't given to accessibility services while it's hidden, only once shown`() {
        show()
        val field = compose.onNode(hasSetTextAction())
        field.performTextInput("open sesame")

        val (text, isPassword) = accessibilityText()
        assertFalse(text, text.contains("open sesame"))
        assertTrue(isPassword)
        val semantics = field.fetchSemanticsNode().config
        assertFalse(semantics[SemanticsProperties.EditableText].text.contains("open sesame"))

        compose.onNodeWithContentDescription("Show password").performClick()

        assertEquals("open sesame", accessibilityText().first)
    }

    @Test
    fun `the keyboard is asked for a password's keys, so it neither learns nor corrects it`() {
        show()

        val asked = editorInfo()

        val kind = asked.inputType and (InputType.TYPE_MASK_CLASS or InputType.TYPE_MASK_VARIATION)
        assertEquals(InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, kind)
        assertEquals(0, asked.inputType and InputType.TYPE_TEXT_FLAG_AUTO_CORRECT)
        assertEquals(EditorInfo.IME_ACTION_GO, asked.imeOptions and EditorInfo.IME_MASK_ACTION)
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

    /**
     * What accessibility services are given of the field: its text, and whether it's a password.
     */
    private fun accessibilityText(): Pair<String, Boolean> {
        val id = compose.onNode(hasSetTextAction()).fetchSemanticsNode().id
        val provider =
            checkNotNull(
                ViewCompat.getAccessibilityDelegate(view)?.getAccessibilityNodeProvider(view)
            )
        val info = checkNotNull(provider.createAccessibilityNodeInfo(id))
        return info.text?.toString().orEmpty() to info.isPassword
    }

    /** What the field, which has the keyboard up for it at once, asks of the keyboard. */
    private fun editorInfo(): EditorInfo {
        val info = EditorInfo()
        compose.runOnIdle { checkNotNull(view.onCreateInputConnection(info)) }
        return info
    }
}
