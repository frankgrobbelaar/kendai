package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Swipes on pages in e-ink, which turn them at once rather than dragging them across. */
@RunWith(RobolectricTestRunner::class)
class SwipesTurnAtOnceTest {
    @get:Rule val compose = createComposeRule()

    private val turns = mutableListOf<PageTurn>()

    /** How far what's under the swipes was dragged across, as Readium's pager would be. */
    private var dragged = 0f

    /** Pages, on a page that can pan as [canPan] says, as a page zoomed in can. */
    private fun show(canPan: (Boolean) -> Boolean = { false }) {
        compose.setContent {
            Box(
                Modifier.size(300.dp).testTag(PAGES).swipesTurnAtOnce(Unit, canPan) { turns += it }
            ) {
                Box(
                    Modifier.fillMaxSize().pointerInput(Unit) {
                        detectHorizontalDragGestures { _, across -> dragged += across }
                    }
                )
            }
        }
    }

    @Test
    fun `a swipe turns the page at once the way it went, and the page under it doesn't move`() {
        show()

        compose.onNodeWithTag(PAGES).performTouchInput { swipeLeft() }
        compose.onNodeWithTag(PAGES).performTouchInput { swipeRight() }

        // Swiping left brings the page on the right, as a tap on the right does.
        assertEquals(listOf(PageTurn.Right, PageTurn.Left), turns)
        assertEquals(0f, dragged)
    }

    @Test
    fun `a page zoomed in pans the way it can, and turns once it can't`() {
        // Zoomed in at its left edge, it can pan right but not left.
        show(canPan = { toRight -> toRight })

        compose.onNodeWithTag(PAGES).performTouchInput { swipeLeft() }
        val panned = dragged
        compose.onNodeWithTag(PAGES).performTouchInput { swipeRight() }

        assertEquals(true, panned < 0f)
        assertEquals(listOf(PageTurn.Left), turns)
    }

    @Test
    fun `a finger held first chooses words, and a drag down isn't a swipe`() {
        show()

        compose.onNodeWithTag(PAGES).performTouchInput {
            down(center)
            advanceEventTime(HELD_MILLIS)
            repeat(STEPS) { moveBy(Offset(-width / 2f / STEPS, 0f)) }
            up()
        }
        compose.onNodeWithTag(PAGES).performTouchInput { swipeUp() }

        assertEquals(emptyList<PageTurn>(), turns)
    }

    private companion object {
        const val PAGES = "pages"

        /** Longer than Android waits before a touch held is a long press. */
        const val HELD_MILLIS = 1_000L
        const val STEPS = 10
    }
}
