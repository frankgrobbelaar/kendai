package io.github.frankgrobbelaar.kendai.ui.reader.pages

import io.github.frankgrobbelaar.kendai.books.FakePdf
import io.github.frankgrobbelaar.kendai.books.PageBox
import io.github.frankgrobbelaar.kendai.books.PageLink
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PageLinksTest {
    private val link = PageLink.ToPage(PageBox(0.1f, 0.1f, 0.9f, 0.2f), page = 2, index = 0)

    @Test
    fun `a page's links are read once, without its text, and kept`() = runTest {
        val pdf = FakePdf(List(3) { emptyList() }, links = mapOf(0 to listOf(link)))
        val links = PageLinks(pdf)

        assertNull(links.kept(0))
        assertEquals(listOf(link), links.of(0))
        assertEquals(listOf(link), links.kept(0))
        assertEquals(listOf(link), links.of(0))
        assertEquals(listOf(0), pdf.reads)
        assertEquals(emptyList<Int>(), pdf.texts)
    }

    @Test
    fun `a page PDFium can't open has no links, nor has a closed PDF or a comic`() = runTest {
        val pdf =
            FakePdf(List(3) { emptyList() }, broken = setOf(1), links = mapOf(0 to listOf(link)))
        val links = PageLinks(pdf)

        assertEquals(emptyList<PageLink>(), links.of(1))
        pdf.close()
        assertEquals(emptyList<PageLink>(), links.of(0))
        assertEquals(emptyList<PageLink>(), PageLinks(null).kept(0))
        assertEquals(emptyList<PageLink>(), PageLinks(null).of(0))
    }
}
