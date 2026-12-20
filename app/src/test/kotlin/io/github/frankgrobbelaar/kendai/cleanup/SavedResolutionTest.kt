package io.github.frankgrobbelaar.kendai.cleanup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SavedResolutionTest {
    @Test
    fun `a page scanned at 600 dpi is drawn at it, and at 300 with Shrink`() {
        // Two inches by three, 1,200 by 1,800 pixels at 600 dpi.
        val card = 144f to 216f
        assertEquals(600f, PdfPageSource.savedDpi(600f, card, MOST_PIXELS, shrunk = false), 0.01f)
        assertEquals(300f, PdfPageSource.savedDpi(600f, card, MOST_PIXELS, shrunk = true), 0.01f)
    }

    @Test
    fun `Shrink draws no page finer than it was scanned, and 300 dpi where that isn't known`() {
        val card = 144f to 216f
        assertEquals(200f, PdfPageSource.savedDpi(200f, card, MOST_PIXELS, shrunk = true), 0.01f)
        assertEquals(300f, PdfPageSource.savedDpi(null, card, MOST_PIXELS, shrunk = true), 0.01f)
    }

    @Test
    fun `a page too big for the pixels it may have is drawn coarser, and Shrink's still 300`() {
        // A4 at 600 dpi has four times the pixels of A4 at 300.
        val a4 = 595f to 842f
        val dpi = PdfPageSource.savedDpi(600f, a4, MOST_PIXELS, shrunk = false)
        val pixels = (a4.first * dpi / POINTS) * (a4.second * dpi / POINTS)
        assertTrue("$dpi dpi, $pixels pixels", dpi < 600f && pixels <= MOST_PIXELS * 1.001f)
        assertEquals(300f, PdfPageSource.savedDpi(600f, a4, MOST_PIXELS, shrunk = true), 0.01f)
    }

    private companion object {
        const val POINTS = 72f
    }
}
