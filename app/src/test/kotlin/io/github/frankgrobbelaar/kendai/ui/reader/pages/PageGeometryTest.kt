package io.github.frankgrobbelaar.kendai.ui.reader.pages

import io.github.frankgrobbelaar.kendai.places.Fit
import io.github.frankgrobbelaar.kendai.places.PagePlace
import org.junit.Assert.assertEquals
import org.junit.Test

class PageGeometryTest {
    @Test
    fun `two pages side by side keep the cover alone, as a printed book opens`() {
        val spreads = Spreads(pages = 5, two = true)

        assertEquals(3, spreads.count)
        assertEquals(listOf(0..0, 1..2, 3..4), (0 until spreads.count).map(spreads::pagesOf))
        assertEquals(listOf(0, 1, 1, 2, 2), (0 until 5).map(spreads::indexOf))
    }

    @Test
    fun `an even number of pages ends with the last alone`() {
        val spreads = Spreads(pages = 4, two = true)

        assertEquals(3, spreads.count)
        assertEquals(3..3, spreads.pagesOf(2))
    }

    @Test
    fun `one page at a time, each is its own spread`() {
        val spreads = Spreads(pages = 3, two = false)

        assertEquals(3, spreads.count)
        assertEquals(1..1, spreads.pagesOf(1))
        assertEquals(2, spreads.indexOf(2))
        assertEquals(2, spreads.indexOf(7))
    }

    @Test
    fun `fitted to the width, a page fills the screen but for the room at its sides`() {
        val column = column(listOf(0.5f, 0.5f), fit = Fit.Width)

        assertEquals(980f, column.pageWidth(0), 0.01f)
        assertEquals(1960f, column.rowHeight(0), 0.01f)
    }

    @Test
    fun `fitted to the page, a tall page fits whole on the screen`() {
        val column = column(listOf(0.25f), fit = Fit.Page)

        // The screen's 2000 high, less the room above the page and the gap below it.
        assertEquals(1970f, column.rowHeight(0), 0.01f)
        assertEquals(492.5f, column.pageWidth(0), 0.01f)
    }

    @Test
    fun `two pages in a row are as tall as each other and share the width`() {
        val column = column(listOf(0.7f, 0.5f, 0.5f), two = true)

        assertEquals(2, column.rows)
        assertEquals(980f, column.rowHeight(1), 0.01f)
        assertEquals(490f, column.pageWidth(1), 0.01f)
        assertEquals(490f, column.pageWidth(2), 0.01f)
        // The cover, alone in its row, is as big as one of a pair.
        assertEquals(490f, column.pageWidth(0), 0.01f)
    }

    @Test
    fun `a place scrolled to is where the screen is found again`() {
        val column = column(List(6) { 0.7f })
        val place = PagePlace(page = 3, zoom = 2f, x = 0.25f, y = 0.4f)

        val scroll = column.scrollTo(place, zoom = 2f)
        val found = column.placeAt(scroll, zoom = 2f, panX = place.x * column.width * 2f)

        assertEquals(3, found.page)
        assertEquals(0.4f, found.y, 0.001f)
        assertEquals(0.25f, found.x, 0.001f)
    }

    @Test
    fun `zooming keeps what's under the fingers where it was`() {
        val column = column(List(6) { 0.7f })
        val before = Scroll(row = 2, offset = 300)
        val focusX = 400f
        val focusY = 900f

        val after = column.zoomed(before, panX = 0f, from = 1f, to = 2f, focusX, focusY)

        assertEquals(
            column.under(before, zoom = 1f, focusY),
            column.under(after.scroll, zoom = 2f, focusY),
            1f,
        )
        // Across, the point under the fingers was 400 in, and is twice as far in at twice the size.
        assertEquals(400f, after.panX)
    }

    @Test
    fun `zooming out at the top of the book can't scroll above it`() {
        val column = column(List(6) { 0.7f })

        val after = column.zoomed(Scroll(0, 0), panX = 0f, from = 2f, to = 1f, 500f, 100f)

        assertEquals(Scroll(0, 0), after.scroll)
        assertEquals(0f, after.panX)
    }

    @Test
    fun `pages zoom in five times, or less where a tall row would be too tall to lay out`() {
        assertEquals(5f, column(listOf(0.7f, 0.5f)).maxZoom)
        // A page 20 times as tall as it's wide is 19,600 high fitted to the width.
        assertEquals(60_000f / 19_600f, column(listOf(0.7f, 0.05f)).maxZoom, 0.001f)
        assertEquals(5f, column(listOf(0.05f), fit = Fit.Page).maxZoom)
    }

    private fun column(aspects: List<Float>, fit: Fit = Fit.Width, two: Boolean = false) =
        PageColumn(
            aspects = aspects,
            spreads = Spreads(aspects.size, two),
            fit = fit,
            width = 1000f,
            height = 2000f,
            side = 10f,
            gap = 10f,
            top = 20f,
            bottom = 10f,
        )

    /** How far down the unzoomed rows the point [focusY] down the screen is. */
    private fun PageColumn.under(scroll: Scroll, zoom: Float, focusY: Float): Float {
        val start = (0 until scroll.row).sumOf { (rowHeight(it) + gapAt(1f)).toDouble() }
        return ((start * zoom + scroll.offset + focusY - top) / zoom).toFloat()
    }
}
