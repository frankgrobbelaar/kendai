package io.github.frankgrobbelaar.kendai.books

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PageLinkTest {
    private val box = PageBox(0.1f, 0.2f, 0.5f, 0.25f)

    @Test
    fun `a link goes to its page in the PDF, or else out to its address`() {
        // The third link PDFium lists on its page.
        assertEquals(
            PageLink.ToPage(box, 4, index = 2),
            pageLinkOf(box, page = 4, uri = null, pages = 10, index = 2),
        )
        // PDFium says -1 for a link to no page, and a damaged PDF's can name a page it hasn't.
        assertEquals(
            PageLink.Out(box, "https://example.com/guide"),
            pageLinkOf(box, page = -1, uri = " https://example.com/guide ", pages = 10, index = 0),
        )
        assertEquals(
            PageLink.Out(box, "mailto:help@example.com"),
            pageLinkOf(box, page = 10, uri = "mailto:help@example.com", pages = 10, index = 0),
        )
    }

    @Test
    fun `a link that goes nowhere, or has no room on the page, isn't one`() {
        assertNull(pageLinkOf(box, page = -1, uri = "", pages = 10, index = 0))
        assertNull(pageLinkOf(box, page = null, uri = null, pages = 10, index = 0))
        assertNull(pageLinkOf(null, page = 4, uri = null, pages = 10, index = 0))
        assertNull(
            pageLinkOf(
                PageBox(0.3f, 0.2f, 0.3f, 0.25f),
                page = 4,
                uri = null,
                pages = 10,
                index = 0,
            )
        )
        assertNull(
            pageLinkOf(
                PageBox(1.1f, 0.2f, 1.3f, 0.25f),
                page = 4,
                uri = null,
                pages = 10,
                index = 0,
            )
        )
    }

    @Test
    fun `a link reaching off the page is cut to it`() {
        assertEquals(
            PageLink.ToPage(PageBox(0f, 0.9f, 0.5f, 1f), 4, index = 0),
            pageLinkOf(
                PageBox(-0.2f, 0.9f, 0.5f, 1.3f),
                page = 4,
                uri = null,
                pages = 10,
                index = 0,
            ),
        )
    }
}
