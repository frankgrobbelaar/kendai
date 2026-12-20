package io.github.frankgrobbelaar.kendai.ui.reader.pages

import io.github.frankgrobbelaar.kendai.books.PageBox
import io.github.frankgrobbelaar.kendai.places.Fit
import io.github.frankgrobbelaar.kendai.places.PagePlace
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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
    fun `a wide page has a spread of its own, and the pages after it pair up from the next`() {
        // A comic's double page is page 4, a wide cover page 0.
        val spreads = Spreads(pages = 9, two = true, wide = setOf(0, 4))

        assertEquals(
            listOf(0..0, 1..2, 3..3, 4..4, 5..6, 7..8),
            (0 until spreads.count).map(spreads::pagesOf),
        )
        assertEquals(listOf(0, 1, 1, 2, 3, 4, 4, 5, 5), (0 until 9).map(spreads::indexOf))
        // A page alone takes half the width, as one of a pair, but not a wide one.
        assertEquals(
            listOf(false, true, true, false, true, true),
            (0 until spreads.count).map(spreads::halves),
        )
        // One page at a time, a wide page is as any other.
        assertEquals(9, Spreads(pages = 9, two = false, wide = setOf(4)).count)
        assertFalse(Spreads(pages = 9, two = false, wide = setOf(4)).halves(4))
    }

    @Test
    fun `split, a wide page is two spreads, a half each, read in turn, but not two by two`() {
        val spreads = Spreads(pages = 5, two = false, wide = setOf(2), split = true)

        assertEquals(listOf(0..0, 1..1, 2..2, 2..2, 3..3, 4..4), (0 until 6).map(spreads::pagesOf))
        assertEquals(
            listOf(null, null, Half.First, Half.Second, null, null),
            (0 until 6).map(spreads::halfOf),
        )
        assertEquals(listOf(0, 1, 2, 4, 5), (0 until 5).map(spreads::indexOf))
        assertEquals(6, (0 until 6).map(spreads::keyOf).toSet().size)
        // Two by two, a wide page has a spread of its own, whole.
        assertEquals(4, Spreads(pages = 5, two = true, wide = setOf(2), split = true).count)
    }

    @Test
    fun `words on a split page are on the half they're across, read either way`() {
        val spreads = Spreads(pages = 5, two = false, wide = setOf(2), split = true)
        val left = PageBox(0.1f, 0.2f, 0.4f, 0.3f)
        val right = PageBox(0.6f, 0.2f, 0.9f, 0.3f)

        assertEquals(listOf(2, 3), listOf(left, right).map { spreads.indexOf(2, it, false) })
        assertEquals(listOf(3, 2), listOf(left, right).map { spreads.indexOf(2, it, true) })
        assertEquals(2, spreads.indexOf(2, null, rightToLeft = false))
        assertEquals(4, spreads.indexOf(3, right, rightToLeft = false))
    }

    @Test
    fun `a wide page in a column of two by two is as big as a pair`() {
        val aspects = listOf(0.5f, 0.5f, 0.5f, 1.4f, 0.5f)
        val column =
            PageColumn(
                aspects = aspects,
                spreads = Spreads(aspects.size, two = true, Spreads.wideOf(aspects)),
                fit = Fit.Width,
                width = 1000f,
                height = 2000f,
                side = 10f,
                gap = 20f,
                top = 30f,
                bottom = 20f,
            )

        // The cover, the pair, the wide page and the last page alone.
        assertEquals(4, column.rows)
        assertEquals(980f, column.pageWidth(3), 0.01f)
        assertEquals(490f, column.pageWidth(4), 0.01f)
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
    fun `a slide deck's last slide is the one read at its end, though it never reaches the middle`() {
        // Slides 551 pixels tall, 561 with the gap: the rows end 3,386 pixels down, with the room
        // above and below, so the furthest scroll has the third row 244 pixels above the screen.
        val slides = column(List(6) { SLIDE })
        val end = Scroll(row = 2, offset = 264)

        assertEquals(5, slides.rowBeingRead(end, zoom = 1f))
        // A little short of the end, the row across the middle is read.
        assertEquals(4, slides.rowBeingRead(Scroll(row = 2, offset = 200), zoom = 1f))
    }

    @Test
    fun `a book is read from its first page at the top, even when it fits on the screen`() {
        val slides = column(List(6) { SLIDE })
        val two = column(List(2) { SLIDE })

        assertEquals(0, slides.rowBeingRead(Scroll(row = 0, offset = 0), zoom = 1f))
        assertEquals(0, two.rowBeingRead(Scroll(row = 0, offset = 0), zoom = 1f))
        // Moved on, the row across the middle of the screen is read.
        assertEquals(1, slides.rowBeingRead(Scroll(row = 0, offset = 100), zoom = 1f))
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

    @Test
    fun `words gone to are brought a third of the way down the screen, and across into view`() {
        // Pages 980 wide and 1,400 tall, on a screen 1,000 by 2,000.
        val column = column(List(6) { 0.7f })
        val words = PageBox(left = 0.5f, top = 0.5f, right = 0.6f, bottom = 0.52f)

        val seen = column.scrollToSee(page = 3, words, zoom = 2f, panX = 0f)

        // Their top is 1,400 down the page at twice its size, brought to 667 down the screen.
        assertEquals(Scroll(row = 3, offset = 733), seen.scroll)
        // Their middle, 10 + 539 across at twice the size, in the middle of the screen.
        assertEquals(598f, seen.panX, 0.5f)
    }

    @Test
    fun `a link's spot, which has no width, goes to the screen's left, as what's read from it starts there`() {
        val column = column(List(6) { 0.7f })
        val spot = PageBox(left = 0.5f, top = 0.1f, right = 0.5f, bottom = 0.1f)

        // 10 + 490 across at twice the size, even from a pan that has it on the screen already.
        assertEquals(1_000f, column.scrollToSee(page = 3, spot, zoom = 2f, panX = 0f).panX, 0.5f)
        assertEquals(1_000f, column.scrollToSee(page = 3, spot, zoom = 2f, panX = 500f).panX, 0.5f)
        // As far as the pages pan.
        assertEquals(500f, column.scrollToSee(page = 3, spot, zoom = 1.5f, panX = 0f).panX, 0.5f)
    }

    @Test
    fun `words near the top of their page are gone to with the page's top, and the pan kept`() {
        val column = column(List(6) { 0.7f })
        val words = PageBox(left = 0.1f, top = 0.1f, right = 0.2f, bottom = 0.12f)

        val seen = column.scrollToSee(page = 3, words, zoom = 2f, panX = 100f)

        assertEquals(Scroll(row = 3, offset = 0), seen.scroll)
        assertEquals(100f, seen.panX)
    }

    @Test
    fun `words low on their page leave it across the middle of the screen`() {
        val column = column(List(6) { 0.7f })
        val words = PageBox(left = 0.1f, top = 0.98f, right = 0.2f, bottom = 1f)

        val seen = column.scrollToSee(page = 3, words, zoom = 1f, panX = 0f)

        // The page is 1,400 tall, so its foot stays half way down the 2,000 of screen.
        assertEquals(Scroll(row = 3, offset = 400), seen.scroll)
    }

    @Test
    fun `words on the second of two pages side by side are found across the row`() {
        // A cover, then rows of two pages 490 wide, in the middle of the 1,000 across.
        val column = column(List(5) { 0.7f }, two = true)
        val words = PageBox(left = 0.1f, top = 0.1f, right = 0.2f, bottom = 0.12f)

        val seen = column.scrollToSee(page = 2, words, zoom = 2f, panX = 0f)

        assertEquals(1, seen.scroll.row)
        // Their middle, 10 + 490 + 73.5 across at twice the size, in the middle of the screen.
        assertEquals(647f, seen.panX, 0.5f)
    }

    @Test
    fun `a sentence is on the screen while all of it is, down and across`() {
        // Pages 980 wide and 1,400 tall, on a screen 1,000 by 2,000, the first 20 down.
        val column = column(List(6) { 0.7f })
        val words = PageBox(left = 0.5f, top = 0.5f, right = 0.6f, bottom = 0.52f)

        // With their page's top at the screen's, they're 720 to 748 down.
        assertTrue(column.shows(page = 3, words, Scroll(row = 3, offset = 0), zoom = 1f, panX = 0f))
        assertTrue(column.shows(page = 3, words, Scroll(row = 3, offset = 715), 1f, panX = 0f))
        assertFalse(column.shows(page = 3, words, Scroll(row = 3, offset = 725), 1f, panX = 0f))
        assertFalse(column.shows(page = 3, words, Scroll(row = 2, offset = 0), 1f, panX = 0f))
        // At twice the size, they're 1,000 to 1,196 across.
        assertFalse(column.shows(page = 3, words, Scroll(row = 3, offset = 1400), 2f, panX = 0f))
        assertTrue(column.shows(page = 3, words, Scroll(row = 3, offset = 1400), 2f, panX = 500f))
    }

    @Test
    fun `a sentence is followed by its first line and as many after it as fit under where it goes`() {
        // Pages 980 wide and 1,400 tall, on a screen 1,000 by 2,000, two thirds of which is under
        // where words gone to are brought.
        val column = column(List(6) { 0.7f })
        // A sentence from the foot of a page's first column on to the top of its second.
        val lines =
            listOf(
                PageBox(left = 0.1f, top = 0.8f, right = 0.45f, bottom = 0.82f),
                PageBox(left = 0.1f, top = 0.83f, right = 0.3f, bottom = 0.85f),
                PageBox(left = 0.55f, top = 0.1f, right = 0.9f, bottom = 0.12f),
            )
        val across =
            listOf(
                PageBox(left = 0.1f, top = 0.5f, right = 0.45f, bottom = 0.52f),
                PageBox(left = 0.55f, top = 0.1f, right = 0.9f, bottom = 0.12f),
            )

        // All of it is 1,050 tall, which fits.
        assertEquals(PageBox(0.1f, 0.1f, 0.9f, 0.85f), column.toFollow(page = 3, lines, zoom = 1f))
        // At twice the size it's 2,100 tall, so it's followed where it starts.
        assertEquals(PageBox(0.1f, 0.8f, 0.45f, 0.85f), column.toFollow(page = 3, lines, zoom = 2f))
        // At twice the size the two columns are 1,568 across, wider than the screen.
        assertEquals(across.first(), column.toFollow(page = 3, across, zoom = 2f))
        assertNull(column.toFollow(page = 3, emptyList(), zoom = 1f))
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

    private companion object {
        /** A slide's width over its height. */
        const val SLIDE = 16 / 9f
    }
}
