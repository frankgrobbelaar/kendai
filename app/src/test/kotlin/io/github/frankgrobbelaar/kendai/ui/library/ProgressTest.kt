package io.github.frankgrobbelaar.kendai.ui.library

import io.github.frankgrobbelaar.kendai.library.BookEntity
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.LibraryBook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** How far through a book its place is, as the library says it. */
@RunWith(RobolectricTestRunner::class)
class ProgressTest {
    private fun book(
        format: BookFormat,
        progression: Double?,
        locator: String? = progression?.let { """{"href": "c.xhtml", "type": "text/html"}""" },
    ) =
        LibraryBook(
            book =
                BookEntity(
                    fingerprint = "book",
                    title = "Book",
                    author = "",
                    series = "",
                    seriesIndex = null,
                    format = format,
                    kind = format.kind,
                    size = 1000,
                    addedAt = 0,
                    hasCover = false,
                    excerpt = "",
                ),
            path = "/Books/book",
            locator = locator,
            progression = progression,
            readAt = progression?.let { 1L },
        )

    /** A locator at [position], as Readium's and kendai's own readers save them. */
    private fun at(position: Int) =
        """{"href": "c.xhtml", "type": "text/html", "locations": {"position": $position}}"""

    @Test
    fun `a book never opened has no progress`() {
        assertNull(progressOf(book(BookFormat.Epub, progression = null), page = true))
    }

    @Test
    fun `how far through is said in whole percent, as the book's reader says it`() {
        // Pages and books are said to the nearest percent; guides, down to it.
        assertEquals(62, progressOf(book(BookFormat.Epub, 0.617), page = false)?.percent)
        assertEquals(40, progressOf(book(BookFormat.Pdf, 38.0 / 96), page = false)?.percent)
        assertEquals(61, progressOf(book(BookFormat.Txt, 0.617), page = false)?.percent)
        assertEquals(0.617f, progressOf(book(BookFormat.Txt, 0.617), page = false)?.fraction)
    }

    @Test
    fun `the page is read from the place, for those that count pages, when it's asked for`() {
        assertEquals(3, progressOf(book(BookFormat.Epub, 0.01, at(3)), page = true)?.page)
        assertEquals(38, progressOf(book(BookFormat.Cbz, 0.4, at(38)), page = true)?.page)
        assertNull(progressOf(book(BookFormat.Epub, 0.01, at(3)), page = false)?.page)
        // A guide's position is its line, not a page.
        assertNull(progressOf(book(BookFormat.Txt, 0.2, at(1204)), page = true)?.page)
        assertNull(progressOf(book(BookFormat.Epub, 0.2), page = true)?.page)
        assertNull(progressOf(book(BookFormat.Epub, 0.2, "not a locator"), page = true)?.page)
    }

    @Test
    fun `only a book read to the end is finished, and only it says a hundred percent`() {
        assertTrue(book(BookFormat.Epub, 1.0).finished)
        assertFalse(book(BookFormat.Epub, 0.999).finished)
        assertFalse(book(BookFormat.Epub, null).finished)
        assertEquals(100, progressOf(book(BookFormat.Epub, 1.0), page = false)?.percent)
        assertEquals(99, progressOf(book(BookFormat.Pdf, 0.996), page = false)?.percent)
    }
}
