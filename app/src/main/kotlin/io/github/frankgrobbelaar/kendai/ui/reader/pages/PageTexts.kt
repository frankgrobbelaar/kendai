package io.github.frankgrobbelaar.kendai.ui.reader.pages

import androidx.compose.runtime.Stable
import io.github.frankgrobbelaar.kendai.books.DrawnText
import io.github.frankgrobbelaar.kendai.books.PageBox
import io.github.frankgrobbelaar.kendai.books.PdfFound
import io.github.frankgrobbelaar.kendai.books.PdfText
import java.io.IOException

/**
 * The text on a [pdf]'s pages, read as words are selected on them, or a search's find is gone to; a
 * comic has none.
 */
@Stable
class PageTexts internal constructor(private val pdf: PdfText?) {
    /**
     * Page [page]'s text, counting from 0, with where each of its letters is drawn; null if it has
     * none, as a scanned page hasn't, or PDFium can't open the page.
     */
    internal suspend fun drawnOn(page: Int): DrawnText? =
        try {
            pdf?.readText(page) { it.drawnText }
        } catch (_: IOException) {
            null
        }

    /**
     * Where the words [found] are drawn on their page, a box for each line they're on; none if
     * PDFium can't open the page, or the PDF has closed.
     */
    internal suspend fun boxesOf(found: PdfFound): List<PageBox> =
        try {
            pdf?.readText(found.page) { it.boxesOf(listOf(found.pageRange)).single() }.orEmpty()
        } catch (_: IOException) {
            emptyList()
        }
}
