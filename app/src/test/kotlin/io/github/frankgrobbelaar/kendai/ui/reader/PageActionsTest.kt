package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class PageActionsTest {
    @get:Rule val compose = createComposeRule()

    private val done = mutableListOf<String>()

    private fun actions(zoom: (() -> Unit)? = { done += "zoom" }): Map<String, () -> Boolean> {
        compose.setContent {
            KendaiTheme {
                Box(
                    Modifier.size(100.dp)
                        .testTag("page")
                        .pageActions(
                            labels = pageActionLabels(),
                            turn = { done += "turn $it" },
                            toggleBars = { done += "bars" },
                            zoom = zoom,
                        )
                )
            }
        }
        val node = compose.onNodeWithTag("page").fetchSemanticsNode()
        return node.config[SemanticsActions.CustomActions].associate { it.label to it.action }
    }

    @Test
    fun `TalkBack can turn the page, show the bars and zoom, as taps and pinches do`() {
        val offered = actions()

        assertEquals(
            setOf("Next page", "Previous page", "Show or hide the bars", "Zoom in or out"),
            offered.keys,
        )
        assertTrue(offered.getValue("Next page")())
        assertTrue(offered.getValue("Previous page")())
        assertTrue(offered.getValue("Show or hide the bars")())
        assertTrue(offered.getValue("Zoom in or out")())
        assertEquals(listOf("turn Forward", "turn Backward", "bars", "zoom"), done)
    }

    @Test
    fun `a page that can't zoom doesn't offer it`() {
        val offered = actions(zoom = null)

        assertEquals(setOf("Next page", "Previous page", "Show or hide the bars"), offered.keys)
    }
}
