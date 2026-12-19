package io.github.frankgrobbelaar.kendai.ui.servers

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.servers.Server
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The SFTP form's port field, with its text measured as Android measures it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w360dp-h780dp")
class PortFieldTest {
    @get:Rule val compose = createComposeRule()

    private val port
        get() = compose.onNode(hasText("Port") and hasSetTextAction())

    private fun show() {
        val actions =
            ServerFormActions(
                onEdit = {},
                onPassword = {},
                onPassphrase = {},
                onPickKey = {},
                onConnect = {},
                onAllowHomeNetwork = {},
                onCancel = {},
                onTrust = {},
                onChangeShare = {},
                onUseShare = {},
                onRemove = {},
                onFolders = {},
                onChooseOnceSaved = {},
                onBack = {},
            )
        compose.setContent {
            KendaiTheme {
                ServerFormScreen(
                    state =
                        ServerFormUiState(
                            kind = Server.Kind.Sftp,
                            editing = false,
                            draft = ServerDraft(host = "nas", port = "65535"),
                        ),
                    actions = actions,
                )
            }
        }
    }

    @Test
    fun `the port field is as wide as the board has it`() {
        show()

        val bounds = port.getBoundsInRoot()
        assertEquals(88f, (bounds.right - bounds.left).value, 0.5f)
    }

    @Test
    @Config(fontScale = 2f)
    fun `the highest port shows whole at the largest font scale`() {
        show()

        val field = port.fetchSemanticsNode()
        val layouts = mutableListOf<TextLayoutResult>()
        assertTrue(
            field.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts) == true
        )
        val digits = layouts.single().getLineRight(0)
        // Within its box, with the room either side and the cursor after it.
        val needs = with(compose.density) { digits + (14 + 2 + 14).dp.toPx() }
        assertTrue("$needs px wanted in ${field.size.width}", needs <= field.size.width + 1)
    }
}
