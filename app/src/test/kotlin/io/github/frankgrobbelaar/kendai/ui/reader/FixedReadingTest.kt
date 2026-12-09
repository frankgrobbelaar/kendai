package io.github.frankgrobbelaar.kendai.ui.reader

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Page.CENTER
import org.readium.r2.shared.publication.Page.LEFT
import org.readium.r2.shared.publication.Page.RIGHT
import org.readium.r2.shared.util.AbsoluteUrl
import org.readium.r2.shared.util.Url
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class FixedReadingTest {
    private val pages =
        listOf(checkNotNull(Url("OEBPS/page1.xhtml")), checkNotNull(Url("OEBPS/page%202.xhtml")))

    private fun served(address: String) = checkNotNull(AbsoluteUrl(address))

    @Test
    fun `a link from one of two pages side by side goes to the page it points to`() {
        val served = served("https://readium_package/OEBPS/page%202.xhtml#panel")

        // The reading order's own address, which Readium finds the page by.
        assertSame(pages[1], pageServedAt(served, pages))
    }

    @Test
    fun `a page's address written another way is still that page`() {
        val served = served("https://readium_package/OEBPS/./page1.xhtml?x=1")

        assertSame(pages[0], pageServedAt(served, pages))
    }

    @Test
    fun `two pages side by side are paired from the start, as the book says each goes`() {
        assertEquals(listOf(0..1, 2..3, 4..4), spreadsOf(List(5) { null }, rightToLeft = false))
        // A cover on the right is alone, as is a page in the centre and one before a left page.
        assertEquals(
            listOf(0..0, 1..2, 3..3, 4..4, 5..6),
            spreadsOf(listOf(RIGHT, LEFT, RIGHT, CENTER, null, LEFT, null), rightToLeft = false),
        )
    }

    @Test
    fun `a right-to-left book's pairs begin on the right`() {
        assertEquals(
            listOf(0..0, 1..2, 3..3),
            spreadsOf(listOf(LEFT, RIGHT, LEFT, RIGHT), rightToLeft = true),
        )
    }

    @Test
    fun `a link out of the book isn't to one of its pages`() {
        assertNull(pageServedAt(served("https://example.com/OEBPS/page1.xhtml"), pages))
        assertNull(pageServedAt(served("https://readium_package/OEBPS/notes.xhtml"), pages))
    }
}
