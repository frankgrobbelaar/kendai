package io.github.frankgrobbelaar.kendai.ui.reader

import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.TouchInjectionScope
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.test.swipeRight
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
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

    /**
     * How far what's under the swipes was dragged, as Readium's pager or a page zoomed in would be.
     */
    private var dragged = Offset.Zero

    /** Pages, on a page that can pan as [canPan] says, as a page zoomed in can. */
    private fun show(canPan: (Offset) -> Boolean = { false }) {
        compose.setContent {
            Box(
                Modifier.size(300.dp).testTag(PAGES).swipesTurnAtOnce(Unit, canPan) { turns += it }
            ) {
                Box(
                    Modifier.fillMaxSize().pointerInput(Unit) {
                        detectDragGestures { _, drag -> dragged += drag }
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
        assertEquals(Offset.Zero, dragged)
    }

    @Test
    fun `a page zoomed in pans the way it can, and turns once it can't`() {
        // Zoomed in at its left edge, it can pan right, up and down, but not left: a finger moving
        // left pans it to its right.
        show(canPan = { moved -> abs(moved.y) >= abs(moved.x) || moved.x < 0 })

        compose.onNodeWithTag(PAGES).performTouchInput { swipeLeft() }
        val panned = dragged
        compose.onNodeWithTag(PAGES).performTouchInput { swipeRight() }

        assertEquals(true, panned.x < 0f)
        assertEquals(listOf(PageTurn.Left), turns)
    }

    @Test
    fun `a drag down a page zoomed in pans it, though it drifts the way it can't pan`() {
        show(canPan = { moved -> abs(moved.y) >= abs(moved.x) || moved.x < 0 })

        compose.onNodeWithTag(PAGES).performTouchInput { drifting(down = 1f) }

        assertEquals(emptyList<PageTurn>(), turns)
        assertEquals(true, dragged.y > 0f)
    }

    @Test
    fun `a drag up or down drifting across turns nothing, and the page under it doesn't move`() {
        show()

        compose.onNodeWithTag(PAGES).performTouchInput { drifting(down = -1f) }
        compose.onNodeWithTag(PAGES).performTouchInput { drifting(down = 1f) }

        assertEquals(emptyList<PageTurn>(), turns)
        assertEquals(Offset.Zero, dragged)
    }

    /**
     * A finger dragged from the middle a third of the way up or [down] the page, drifting right by
     * a tenth of that, further than the touch slop, as a finger seldom goes straight.
     */
    private fun TouchInjectionScope.drifting(down: Float) {
        down(center)
        repeat(STEPS) { moveBy(Offset(height / 30f / STEPS, down * height / 3f / STEPS)) }
        up()
    }

    @Test
    fun `a drag down that sets off across turns nothing, as it's judged by how far it went in all`() {
        show()

        compose.onNodeWithTag(PAGES).performTouchInput {
            down(center)
            // Across first, past the touch slop, then a long way down.
            moveBy(Offset(NUDGE.toPx(), 0f))
            repeat(STEPS) { moveBy(Offset(0f, height / 3f / STEPS)) }
            up()
        }

        assertEquals(emptyList<PageTurn>(), turns)
    }

    @Test
    fun `a swipe across that sets off down turns the page, and a nudge across doesn't`() {
        show()

        compose.onNodeWithTag(PAGES).performTouchInput {
            down(center)
            moveBy(Offset(0f, NUDGE.toPx()))
            repeat(STEPS) { moveBy(Offset(-width / 2f / STEPS, 0f)) }
            up()
        }
        compose.onNodeWithTag(PAGES).performTouchInput {
            down(center)
            repeat(STEPS) { moveBy(Offset(-NUDGE.toPx() / STEPS, 0f)) }
            up()
        }

        assertEquals(listOf(PageTurn.Right), turns)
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

        /** Further than the touch slop, but not as far as a swipe goes. */
        val NUDGE = 20.dp
    }
}
