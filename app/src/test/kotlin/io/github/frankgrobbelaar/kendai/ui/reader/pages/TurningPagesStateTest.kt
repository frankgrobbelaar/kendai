package io.github.frankgrobbelaar.kendai.ui.reader.pages

import androidx.compose.ui.unit.IntSize
import io.github.frankgrobbelaar.kendai.places.PagePlace
import kotlinx.coroutines.test.TestScope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pages turned a spread at a time, laid out anew as a panel beside them opens and closes. */
class TurningPagesStateTest {
    private val state = TurningPagesState(start = 10, opened = 1, scope = TestScope())

    @Test
    fun `a page alone, shown with the one beside it and then alone again, is still the reader's`() {
        state.layOut(Spreads(pages = 20, two = false))

        // Pages 9 and 10, counting from 0, are shown together.
        state.layOut(Spreads(pages = 20, two = true))
        assertEquals(10, state.page())
        assertEquals(PagePlace(page = 10), state.placeAmong(9..10))

        state.layOut(Spreads(pages = 20, two = false))
        assertEquals(10, state.page())
    }

    @Test
    fun `turned to the next two, the reader is on the first of them`() {
        state.layOut(Spreads(pages = 20, two = false))
        state.layOut(Spreads(pages = 20, two = true))

        assertEquals(PagePlace(page = 11), state.placeAmong(11..12))
        assertEquals(PagePlace(page = 9), state.placeAmong(9..10))
    }

    @Test
    fun `a jump to either page of the two shown is where the reader is`() {
        state.layOut(Spreads(pages = 20, two = false))
        state.layOut(Spreads(pages = 20, two = true))

        // Page 10, the reader's, is shown with page 9.
        state.goTo(9, null)

        assertEquals(9, state.page())
        assertEquals(PagePlace(page = 9), state.placeAmong(9..10))
    }

    @Test
    fun `zooming in the middle, as TalkBack asks, zooms in and a second time back out`() {
        state.eink = true
        state.box = IntSize(400, 800)

        state.zoomAtMiddle()
        assertTrue(state.zoom > 1f)

        state.zoomAtMiddle()
        assertEquals(1f, state.zoom, 0f)
    }

    @Test
    fun `zooming in the middle before the pages are laid out is safe`() {
        state.eink = true

        state.zoomAtMiddle()

        assertTrue(state.zoom >= 1f)
    }
}
