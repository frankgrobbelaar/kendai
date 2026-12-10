package io.github.frankgrobbelaar.kendai.ui.kit

import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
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
     * The field low on a form that scrolls, over a bar the keyboard pushes up, as on a server's.
     */
    private fun showFieldOnForm() {
        compose.setContent {
            view = LocalView.current
            KendaiTheme {
                Column(Modifier.fillMaxSize().imePadding()) {
                    Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                        Spacer(Modifier.height(560.dp))
                        KendaiField(
                            label = "Password",
                            state = state,
                            secret = true,
                            hint = "Kept encrypted on this phone",
                        )
                        Spacer(Modifier.height(400.dp))
                    }
                    Box(Modifier.fillMaxWidth().height(80.dp).testTag("bar"))
                }
            }
        }
        compose.onNode(hasSetTextAction()).performClick()
    }

    /** Android saying the keyboard is [height] high. */
    private fun keyboardAt(height: Dp) {
        val bottom = with(compose.density) { height.roundToPx() }
        ViewCompat.dispatchApplyWindowInsets(
            view,
            WindowInsetsCompat.Builder()
                .setInsets(WindowInsetsCompat.Type.ime(), Insets.of(0, 0, 0, bottom))
                .setVisible(WindowInsetsCompat.Type.ime(), true)
                .build(),
        )
    }

    /** Whether the whole field, hint and all, is above the bar. */
    private fun assertFieldAboveBar() {
        val field = compose.onNode(hasSetTextAction()).getUnclippedBoundsInRoot()
        val bar = compose.onNodeWithTag("bar").getUnclippedBoundsInRoot()
        assertTrue(
            "The field ends at ${field.bottom}, the bar starts at ${bar.top}",
            field.bottom <= bar.top,
        )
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

    @Test
    @Config(qualifiers = "w360dp-h780dp")
    fun `a field the keyboard comes up over is brought into sight whole`() {
        showFieldOnForm()

        compose.runOnUiThread { keyboardAt(KEYBOARD) }

        compose.waitForIdle()
        assertFieldAboveBar()
    }

    @Test
    @Config(qualifiers = "w360dp-h780dp")
    fun `a field the keyboard slides up over is brought into sight whole once it's up`() {
        showFieldOnForm()

        compose.mainClock.autoAdvance = false
        for (step in 1..KEYBOARD_FRAMES) {
            compose.runOnUiThread { keyboardAt(KEYBOARD * step / KEYBOARD_FRAMES) }
            compose.mainClock.advanceTimeByFrame()
        }
        compose.mainClock.autoAdvance = true

        compose.waitForIdle()
        assertFieldAboveBar()
    }

    private companion object {
        val KEYBOARD = 320.dp
        const val KEYBOARD_FRAMES = 12
    }
}
