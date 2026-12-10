package io.github.frankgrobbelaar.kendai.ui.kit

import android.view.View
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.core.view.ViewCompat
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FieldTest {
    @get:Rule val compose = createComposeRule()

    private val password = "correct-horse-battery"
    private val state = TextFieldState(password)
    private lateinit var view: View

    private fun showField() {
        compose.setContent {
            view = LocalView.current
            KendaiTheme { KendaiField(label = "Password", state = state, secret = true) }
        }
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

    @Test
    fun `a password isn't given to accessibility services, though it can still be typed`() {
        showField()

        val (text, isPassword) = accessibilityText()
        assertFalse(text, text.contains(password))
        assertTrue(isPassword)
        val semantics = compose.onNode(hasSetTextAction()).fetchSemanticsNode().config
        assertFalse(semantics[SemanticsProperties.EditableText].text.contains(password))

        compose.onNode(hasSetTextAction()).performTextReplacement("tr0ub4dor")
        assertEquals("tr0ub4dor", state.text.toString())
        assertFalse(accessibilityText().first.contains("tr0ub4dor"))
    }

    @Test
    fun `a password shown on purpose is shown to accessibility services too`() {
        showField()

        compose.onNodeWithContentDescription("Show password").performClick()

        assertEquals(password, accessibilityText().first)
    }
}
