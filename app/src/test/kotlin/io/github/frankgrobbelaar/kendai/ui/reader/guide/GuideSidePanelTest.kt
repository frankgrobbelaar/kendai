package io.github.frankgrobbelaar.kendai.ui.reader.guide

import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import io.github.frankgrobbelaar.kendai.MainActivity
import io.github.frankgrobbelaar.kendai.ui.waitForText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The guide reader on a tablet on its side, where its sections and its search open in a panel
 * beside the guide, as on the Tablet guide board, and stay open as the reader goes places from
 * them.
 */
// Text is measured as a tablet measures it, so the guide is laid out in rows.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h800dp")
class GuideSidePanelTest : GuideScreenTesting() {
    private val archive = lines.indexOf("[WLK03] CHAPTER 3: THE SUNKEN ARCHIVE")

    /** Opens the sections, and goes to the Sunken Archive from them. */
    private fun goToArchive() {
        compose.onNodeWithContentDescription("Sections").performClick()
        compose.onNodeWithText("The Sunken Archive").performClick()
        compose.waitForText("WLK03 · line ${archive + 1} of $total")
    }

    @Test
    fun `the sections open beside the guide, and stay open as it goes to one, until hidden`() {
        open()

        goToArchive()

        val panel = compose.onNodeWithText("The Sunken Archive").getBoundsInRoot()
        val line = compose.onNodeWithText(lines[archive]).getBoundsInRoot()
        assertTrue(
            "The panel ends at ${panel.right}, the guide starts at ${line.left}",
            panel.right <= line.left,
        )
        compose.onNodeWithContentDescription("Hide sections").performClick()
        compose.onNodeWithText("The Sunken Archive").assertDoesNotExist()
        compose.onNodeWithContentDescription("Sections").assertIsDisplayed()
    }

    @Test
    fun `Back hides the sections beside the guide, and then goes back to where the reader was`() {
        open()
        goToArchive()

        compose.runOnIdle { back.onBackPressed() }
        compose.onNodeWithText("The Sunken Archive").assertDoesNotExist()
        compose.onNodeWithText("WLK03 · line ${archive + 1} of $total").assertIsDisplayed()

        compose.runOnIdle { back.onBackPressed() }
        compose.waitForText("Line 1 of $total")
    }

    @Test
    fun `a find in the search beside the guide goes to its line, and the search stays open`() {
        open()

        search("sunken archive", archive)
        compose.onNodeWithText("line ${archive + 1}").performClick()

        compose.waitForText("Back to line 1")
        compose.onNodeWithContentDescription("Search the guide").assertIsDisplayed()
        compose.onNodeWithText("line ${archive + 1}").assertIsDisplayed()
    }

    @Test
    fun `the search's button hides the search beside the guide again`() {
        open()

        compose.onNodeWithContentDescription("Search").performClick()
        compose.onNodeWithContentDescription("Hide search").performClick()

        compose.onNodeWithContentDescription("Search the guide").assertDoesNotExist()
        compose.onNodeWithContentDescription("Search").assertIsDisplayed()
    }

    @Test
    fun `TalkBack names the sections beside the guide`() {
        open()

        compose.onNodeWithContentDescription("Sections").performClick()

        compose
            .onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Sections"))
            .assertExists()
    }

    @Test
    fun `with the search beside the guide, its keys turn it, but the search's field has the arrows`() {
        val keys = kendai()
        open(keysTo = keys)

        compose.onNodeWithContentDescription("Search").performClick()
        compose.onNodeWithContentDescription("Search the guide").assertIsFocused()

        compose.runOnIdle {
            assertEquals(true, keys.pageKeys?.invoke(press(KeyEvent.KEYCODE_PAGE_DOWN)))
            assertEquals(false, keys.pageKeys?.invoke(press(KeyEvent.KEYCODE_DPAD_RIGHT)))
        }
    }

    @Test
    fun `the arrows are the sections' filter's while it has them`() {
        val keys = kendai()
        open(keysTo = keys)

        compose.onNodeWithContentDescription("Sections").performClick()
        compose.onNodeWithContentDescription("Find a section").performClick()
        compose.onNodeWithContentDescription("Find a section").assertIsFocused()

        compose.runOnIdle {
            assertEquals(false, keys.pageKeys?.invoke(press(KeyEvent.KEYCODE_DPAD_RIGHT)))
        }
    }

    /**
     * kendai's activity, which the keys go to, with its window made, through which the reader puts
     * Android's bars away.
     */
    private fun kendai(): MainActivity =
        Robolectric.buildActivity(MainActivity::class.java).get().also {
            checkNotNull(it.window.decorView)
        }

    /** A key pressed down. */
    private fun press(key: Int) = KeyEvent(KeyEvent.ACTION_DOWN, key)

    @Test
    @Config(qualifiers = "w411dp-h891dp")
    fun `on a phone, the sections close as the guide goes to one`() {
        open()

        goToArchive()

        compose.onNodeWithText("The Sunken Archive").assertDoesNotExist()
    }
}
