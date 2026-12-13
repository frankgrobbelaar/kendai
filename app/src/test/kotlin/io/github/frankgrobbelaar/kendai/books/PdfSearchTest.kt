package io.github.frankgrobbelaar.kendai.books

import io.github.frankgrobbelaar.kendai.convert.PdfLine
import java.util.Locale
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PdfSearchTest {
    /**
     * A PDF of [pages] of text, as PDFium reads them; a missing page is where the PDF was closed.
     * Each page whose text is read is kept in [reads]. Search doesn't ask where words are drawn.
     */
    private class FakePdf(private val pages: List<String?>) : PdfText {
        override val pageCount = pages.size

        val reads = mutableListOf<Int>()

        override suspend fun <T> readText(index: Int, read: (PdfPageText) -> T): T? {
            val page = pages[index] ?: return null
            reads += index
            return read(
                object : PdfPageText {
                    override val text = page
                    override val lines = emptyList<PdfLine>()
                    override val drawnText = null

                    override val links = emptyList<PageLink>()

                    override fun boxesOf(ranges: List<IntRange>) =
                        error("Search asked where words are drawn")
                }
            )
        }
    }

    private fun search(vararg pages: String?) = PdfSearch(FakePdf(pages.toList()), Locale.ENGLISH)

    /**
     * A page's text as PDFium reads it: its [lines], a carriage return and a new line after each.
     */
    private fun page(vararg lines: String) = lines.joinToString(LINE_END)

    @Test
    fun `finds the words on each page, whatever their case and accents`() = runTest {
        val searched =
            search(page("Call me Ishmael."), "", page("No, call me ISHMAËL,", "said he."))
                .find("ishmael")
                .toList()

        assertEquals(listOf(1f / 3, 2f / 3, 1f), searched.map { it.done })
        val found = searched.flatMap { it.found }
        assertEquals(listOf(0, 2), found.map { it.page })
        assertEquals(listOf(8, 12), found.map { it.at })
        assertEquals(12..18, found[1].pageRange)
        assertEquals(Snippet("No, call me ", "ISHMAËL", ", said he."), found[1].snippet)
    }

    @Test
    fun `finds words across lines, and words split across them`() = runTest {
        val searched = search(page("The gar-", "den path, the", "garden gate")).find("the garden")
        val found = searched.toList().flatMap { it.found }

        assertEquals(listOf(0, 17), found.map { it.at })
        // The page's own letters, line breaks and the hyphen among them.
        assertEquals(listOf(0..12, 20..30), found.map { it.pageRange })
    }

    @Test
    fun `stops at the most it lists, and once the PDF is closed`() = runTest {
        val full = search("a a", "a a a", "a").find("a", most = 4).toList()
        assertEquals(listOf(2, 2), full.map { it.found.size })
        assertEquals(listOf(false, true), full.map { it.full })

        val closed = search("a", null, "a").find("a").toList()
        assertEquals(listOf(1f / 3), closed.map { it.done })
    }

    @Test
    fun `a search after the first finds words without reading the pages again`() = runTest {
        val pdf = FakePdf(listOf(page("Call me Ishmael."), page("No, call me Ahab.")))
        val search = PdfSearch(pdf, Locale.ENGLISH)
        search.find("ishmael").toList()

        val found = search.find("call me").toList().flatMap { it.found }

        assertEquals(listOf(0, 1), pdf.reads)
        assertEquals(listOf(0, 1), found.map { it.page })
    }

    @Test
    fun `keeps no more of the pages' text than it can hold`() = runTest {
        val pdf = FakePdf(listOf("Call", "me", "Ishmael"))
        val search = PdfSearch(pdf, Locale.ENGLISH, mostKept = 6)
        search.find("ahab").toList()

        search.find("ahab").toList()

        // The first two pages' six letters are kept, and the last page is read again.
        assertEquals(listOf(0, 1, 2, 2), pdf.reads)
    }

    @Test
    fun `lines run on with a space, and split words are whole again`() {
        val text =
            page("The gar-", "den path", " leads  on,") + "\nbeyond the exam${SOFT_HYPHEN}ple."
        assertEquals("The garden path leads on, beyond the example.", searchTextOf(text).text)
        val pdfium = page("exam$PDFIUM_HYPHEN", "ple and exam${SOFT_HYPHEN}ple")
        assertEquals("example and example", searchTextOf(pdfium).text)
    }

    @Test
    fun `a hyphen before a capital or a number stays`() {
        val text = page("Jean-", "Pierre, 1990-", "2000, and well -", "known")
        assertEquals("Jean-Pierre, 1990-2000, and well - known", searchTextOf(text).text)
    }

    @Test
    fun `says where in the page's text each part was`() {
        val searched = searchTextOf(page("The gar-", "den", "", "path"))

        assertEquals("The garden path", searched.text)
        assertEquals(4..12, searched.pageRange(4..9))
        assertEquals(17..20, searched.pageRange(11..14))
    }

    @Test
    fun `a mark has a box for each line, however PDFium splits it`() {
        // "Seeds" as PDFium can give it: a box for "S", for "ee", for "d", taller, and for "s";
        // then
        // the next line, and a superscript on it.
        val boxes =
            listOf(
                PageBox(0.10f, 0.20f, 0.14f, 0.24f),
                PageBox(0.14f, 0.21f, 0.20f, 0.24f),
                PageBox(0.20f, 0.195f, 0.23f, 0.24f),
                PageBox(0.23f, 0.21f, 0.26f, 0.24f),
                PageBox(0.10f, 0.26f, 0.30f, 0.30f),
                PageBox(0.30f, 0.255f, 0.32f, 0.275f),
            )

        assertEquals(
            listOf(PageBox(0.10f, 0.195f, 0.26f, 0.24f), PageBox(0.10f, 0.255f, 0.32f, 0.30f)),
            linesOf(boxes),
        )
    }

    private companion object {
        const val LINE_END = "\r\n"

        /** Unicode's soft hyphen, and how PDFium spells one at the end of a line. */
        val SOFT_HYPHEN = Char(0xAD)
        val PDFIUM_HYPHEN = Char(2)
    }
}
