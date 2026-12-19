package io.github.frankgrobbelaar.kendai.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner

/** The reader's page in a fixed-layout book, as Readium shows one page at a time, or two. */
@RunWith(RobolectricTestRunner::class)
class FixedPlaceTest {
    private val pages = (1..8).map { checkNotNull(Url("page-$it.xhtml")) }

    /** The cover alone, then two at a time. */
    private val place = FixedPlace(pages, spreads = listOf(0..0, 1..2, 3..4, 5..6, 7..7))

    private fun page(number: Int) = Locator(pages[number - 1], MediaType.XHTML)

    @Test
    fun `a page alone that comes to be shown with the one before it is still the reader's`() {
        place.moveTo(page(5), two = false)

        // Readium says it's at the first of the two.
        assertEquals(page(5), place.moveTo(page(4), two = true))
        assertEquals(page(5), place.at)
    }

    @Test
    fun `the screen shows the page Readium shows, and the one beside it in a spread`() {
        val spread = place.screenOf(page(4), two = true)
        assertTrue(spread(page(5)))
        assertFalse(spread(page(6)))

        val alone = place.screenOf(page(4), two = false)
        assertTrue(alone(page(4)))
        assertFalse(alone(page(5)))
    }

    @Test
    fun `turned on from two side by side, or shown alone, the reader is where Readium says`() {
        place.moveTo(page(5), two = false)
        place.moveTo(page(4), two = true)

        assertEquals(page(6), place.moveTo(page(6), two = true))
        assertEquals(page(7), place.moveTo(page(7), two = false))
        assertEquals(page(6), place.moveTo(page(6), two = false))
    }
}
