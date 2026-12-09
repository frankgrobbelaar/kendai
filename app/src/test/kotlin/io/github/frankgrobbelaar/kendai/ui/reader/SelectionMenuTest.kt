package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w360dp-h780dp")
class SelectionMenuTest {
    @get:Rule val compose = createComposeRule()

    private val asked = mutableListOf<String>()

    /** The screen's safe area, and a menu 900 pixels wide and 300 high. */
    private val area = IntRect(left = 36, top = 100, right = 1044, bottom = 2200)
    private val menu = IntSize(900, 300)

    @Test
    fun `the menu floats above the selection, centred on it`() {
        val selection = Rect(left = 400f, top = 1000f, right = 700f, bottom = 1100f)

        assertEquals(IntOffset(100, 680), menuPlace(selection, menu, area, above = 20, below = 80))
    }

    @Test
    fun `with no room above, the menu goes below the selection, clear of its handles`() {
        val selection = Rect(left = 100f, top = 150f, right = 300f, bottom = 200f)

        assertEquals(IntOffset(36, 280), menuPlace(selection, menu, area, above = 20, below = 80))
    }

    @Test
    fun `with room on neither side, the menu goes on the side with more`() {
        val tall = Rect(left = 100f, top = 300f, right = 900f, bottom = 2150f)
        val low = Rect(left = 100f, top = 150f, right = 900f, bottom = 2000f)

        assertEquals(IntOffset(50, 100), menuPlace(tall, menu, area, above = 20, below = 80))
        assertEquals(IntOffset(50, 1900), menuPlace(low, menu, area, above = 20, below = 80))
    }

    @Test
    fun `selected text can be highlighted in a colour, noted, looked up, copied or shared`() {
        compose.setContent { KendaiTheme { Card() } }

        compose.onNodeWithContentDescription("Highlight in ochre").performClick()
        compose.onNodeWithText("Note").performClick()
        compose.onNodeWithText("Look up").performClick()
        compose.onNodeWithText("Copy").performClick()
        compose.onNodeWithText("Share").performClick()

        assertEquals(listOf("highlight Ochre", "note", "look up", "copy", "share"), asked)
    }

    @Test
    fun `e-ink highlights with one button, as it has no colours`() {
        compose.setContent { KendaiTheme(eink = true) { Card() } }

        compose.onNodeWithContentDescription("Highlight in ochre").assertDoesNotExist()
        compose.onNodeWithText("Highlight").performClick()

        assertEquals(listOf("highlight Seal"), asked)
    }

    @Composable
    private fun Card() {
        SelectionCard(
            onHighlight = { asked += "highlight $it" },
            onNote = { asked += "note" },
            onLookUp = { asked += "look up" },
            onCopy = { asked += "copy" },
            onShare = { asked += "share" },
        )
    }
}
