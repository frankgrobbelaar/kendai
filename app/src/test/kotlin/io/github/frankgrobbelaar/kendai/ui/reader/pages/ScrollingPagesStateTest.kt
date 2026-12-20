package io.github.frankgrobbelaar.kendai.ui.reader.pages

import io.github.frankgrobbelaar.kendai.places.Fit
import io.github.frankgrobbelaar.kendai.places.PagePlace
import kotlinx.coroutines.test.TestScope
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A PDF's pages scrolling down the screen, laid out anew as a panel beside them opens and closes.
 */
class ScrollingPagesStateTest {
    private val state = ScrollingPagesState(PagePlace(page = 10), opened = 1, scope = TestScope())

    /** Twenty pages down the screen, one to a row or two. */
    private fun column(two: Boolean) =
        PageColumn(
            aspects = List(20) { 0.7f },
            spreads = Spreads(pages = 20, two = two),
            fit = Fit.Width,
            width = 1000f,
            height = 2000f,
            side = 10f,
            gap = 10f,
            top = 20f,
            bottom = 10f,
        )

    @Test
    fun `a page alone, shown in a row with the one beside it and then alone again, is still the reader's`() {
        state.layOut(column(two = false))

        // Pages 9 and 10, counting from 0, share a row.
        state.layOut(column(two = true))
        assertEquals(10, state.place()?.page)

        state.layOut(column(two = false))
        assertEquals(10, state.place()?.page)
    }

    @Test
    fun `scrolled to another row of two, the reader is at its first page`() {
        state.layOut(column(two = false))
        state.layOut(column(two = true))

        state.goTo(PagePlace(page = 12))
        assertEquals(11, state.place()?.page)
        state.goTo(PagePlace(page = 10))
        assertEquals(9, state.place()?.page)
    }
}
