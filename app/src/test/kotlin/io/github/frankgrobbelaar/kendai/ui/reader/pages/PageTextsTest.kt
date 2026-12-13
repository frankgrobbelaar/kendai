package io.github.frankgrobbelaar.kendai.ui.reader.pages

import io.github.frankgrobbelaar.kendai.books.FakePdf
import io.github.frankgrobbelaar.kendai.books.FakePdf.Companion.line
import io.github.frankgrobbelaar.kendai.books.PageBox
import io.github.frankgrobbelaar.kendai.books.PdfFound
import io.github.frankgrobbelaar.kendai.books.PdfSearch
import io.github.frankgrobbelaar.kendai.books.Snippet
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PageTextsTest {
    private val pdf =
        FakePdf(
            listOf(listOf(line("Call me Ishmael.", row = 0)), listOf(line("Broken", row = 0))),
            broken = setOf(1),
        )

    @Test
    fun `a search's find is drawn where PDFium says, read as it's gone to`() = runTest {
        val found = PdfSearch(pdf, Locale.ENGLISH).find("ishmael").first().found.single()
        pdf.reads.clear()

        val boxes = PageTexts(pdf).boxesOf(found)

        assertEquals(listOf(PageBox(8f, 0f, 14f, 1f)), boxes)
        assertEquals(listOf(0), pdf.reads)
    }

    @Test
    fun `a find on a page PDFium can't open, or with no PDF, is drawn nowhere`() = runTest {
        val found = PdfFound(page = 1, at = 0, pageRange = 0..5, Snippet("", "Broken", ""))

        assertEquals(emptyList<PageBox>(), PageTexts(pdf).boxesOf(found))
        assertEquals(emptyList<PageBox>(), PageTexts(null).boxesOf(found))
    }
}
