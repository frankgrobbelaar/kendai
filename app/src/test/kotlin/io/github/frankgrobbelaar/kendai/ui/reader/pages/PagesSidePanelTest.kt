package io.github.frankgrobbelaar.kendai.ui.reader.pages

import androidx.activity.BackEventCompat
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import io.github.frankgrobbelaar.kendai.books.OutlineEntry
import io.github.frankgrobbelaar.kendai.ui.theme.KendaiTheme
import kotlinx.collections.immutable.persistentListOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The page reader on a tablet on its side, where a PDF's contents open in a panel beside the pages,
 * and stay open as the reader goes places from them.
 */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w1280dp-h800dp")
class PagesSidePanelTest : PagesScreenHarness() {
    private lateinit var back: OnBackPressedDispatcher

    /** A PDF of three pages, whose outline goes to the last, open at its outline. */
    private fun openOutline() {
        val pdf =
            pdf()
                .copy(
                    aspects = persistentListOf(ASPECT, ASPECT, ASPECT),
                    outline = persistentListOf(OutlineEntry("2. Soil", depth = 0, page = 2)),
                )
        compose.setContent {
            back = checkNotNull(LocalOnBackPressedDispatcherOwner.current).onBackPressedDispatcher
            KendaiTheme {
                PagesScreen(state = pdf, actions = actions, leaving = false, onBack = {})
            }
        }
        // A tap shows the bars.
        compose.onRoot().performTouchInput { click(center) }
        compose.mainClock.advanceTimeBy(DOUBLE_TAP_MILLIS)
        compose.onNodeWithContentDescription("Contents").performClick()
        compose.onNodeWithText("Outline").performClick()
    }

    @Test
    fun `the contents open beside the pages, and stay open with the bars as the reader goes to one`() {
        openOutline()

        compose.onNodeWithText("2. Soil").performClick()
        compose.waitForIdle()

        assertEquals(listOf(2), jumps)
        compose.onNodeWithText("2. Soil").assertIsDisplayed()
        val panel = compose.onNodeWithText("Outline").getBoundsInRoot()
        val page = compose.onNodeWithContentDescription("Page 3").getBoundsInRoot()
        assertTrue(
            "The panel ends at ${panel.right}, the page starts at ${page.left}",
            panel.right <= page.left,
        )
        compose.onNodeWithContentDescription("Hide contents").performClick()
        compose.onNodeWithText("2. Soil").assertDoesNotExist()
    }

    @Test
    fun `Back hides the contents beside the pages`() {
        openOutline()

        compose.runOnIdle { back.onBackPressed() }

        compose.onNodeWithText("2. Soil").assertDoesNotExist()
        compose.onNodeWithContentDescription("Contents").assertIsDisplayed()
    }

    @Test
    fun `Back's gesture shrinks the contents beside the pages toward their side, and they close as it ends`() {
        openOutline()
        val open = panel()

        compose.runOnIdle {
            back.dispatchOnBackStarted(gesture(progress = 0f))
            back.dispatchOnBackProgressed(gesture(progress = 1f))
        }
        val going = panel()

        assertEquals(open.left.value, going.left.value, EDGE)
        assertTrue("${open.width} wide went to ${going.width}", going.width < open.width)
        assertTrue("${open.height} high went to ${going.height}", going.height < open.height)
        compose.runOnIdle { back.onBackPressed() }
        compose.onNodeWithText("2. Soil").assertDoesNotExist()
    }

    @Test
    fun `the contents beside the pages grow back as Back's gesture is given up, and stay open`() {
        openOutline()
        val open = panel()

        compose.runOnIdle {
            back.dispatchOnBackStarted(gesture(progress = 0f))
            back.dispatchOnBackProgressed(gesture(progress = 0.5f))
            back.dispatchOnBackCancelled()
        }

        val again = panel()
        assertEquals(open.width.value, again.width.value, EDGE)
        assertEquals(open.height.value, again.height.value, EDGE)
        compose.onNodeWithText("2. Soil").assertIsDisplayed()
    }

    /** Where the panel beside the pages is, as TalkBack finds it by its name. */
    private fun panel(): DpRect =
        compose
            .onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Contents"))
            .getBoundsInRoot()

    /** Back's gesture [progress] of the way, from the screen's right edge, away from the panel. */
    private fun gesture(progress: Float) =
        BackEventCompat(
            touchX = 1200f,
            touchY = 400f,
            progress = progress,
            swipeEdge = BackEventCompat.EDGE_RIGHT,
        )

    @Test
    @Config(qualifiers = "w411dp-h891dp")
    fun `on a phone, the contents close as the reader goes to a page`() {
        openOutline()

        compose.onNodeWithText("2. Soil").performClick()
        compose.waitForIdle()

        assertEquals(listOf(2), jumps)
        compose.onNodeWithText("2. Soil").assertDoesNotExist()
    }

    private companion object {
        /** A page's width to its height. */
        const val ASPECT = 0.7f

        /** How far an edge can be out, in dp, as the panel's drawn in whole pixels. */
        const val EDGE = 0.5f
    }
}
