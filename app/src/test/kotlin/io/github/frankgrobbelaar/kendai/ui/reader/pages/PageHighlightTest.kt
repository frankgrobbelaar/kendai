package io.github.frankgrobbelaar.kendai.ui.reader.pages

import io.github.frankgrobbelaar.kendai.books.FakePdf
import io.github.frankgrobbelaar.kendai.books.FakePdf.Companion.line
import io.github.frankgrobbelaar.kendai.places.HighlightColour
import io.github.frankgrobbelaar.kendai.places.PagePlace
import io.github.frankgrobbelaar.kendai.places.boxes
import io.github.frankgrobbelaar.kendai.places.locatorOf
import io.github.frankgrobbelaar.kendai.places.toLocator
import io.github.frankgrobbelaar.kendai.places.toPagePlace
import io.github.frankgrobbelaar.kendai.ui.reader.HighlightRow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PageHighlightTest {
    private val pdf =
        FakePdf(
            listOf(
                listOf(line("A garden.", row = 0)),
                listOf(line("Call me Ishmael. Some", row = 0), line("years ago.", row = 1)),
            )
        )

    @Test
    fun `words selected on a page are kept with their page, PDFium's letters and their lines`() =
        runTest {
            val text = checkNotNull(pdf.readText(1) { it.drawnText })

            val selected = selectedOn(page = 1, pages = 4, text = text, range = 8..27)

            val locations = selected.locator.locations
            assertEquals("Ishmael. Some years", selected.words)
            assertEquals(8..27, selected.letters)
            assertEquals(PagePlace(page = 1), selected.locator.toPagePlace())
            assertEquals(8.0 / text.text.length, checkNotNull(locations.progression), 1e-9)
            assertEquals(
                (1 + 8.0 / text.text.length) / 4,
                checkNotNull(locations.totalProgression),
                1e-9,
            )
            // Kept and read back, the words are drawn where they were, a box for each line.
            val kept = checkNotNull(locatorOf(selected.locator.toJSON().toString()))
            assertEquals(2, kept.boxes().size)
            assertEquals(text.boxesOf(8..27), kept.boxes())
        }

    @Test
    fun `highlights are drawn on their pages, a noted one underlined, and a place without words nowhere`() =
        runTest {
            val text = checkNotNull(pdf.readText(1) { it.drawnText })
            val ishmael = selectedOn(page = 1, pages = 4, text = text, range = 8..14).locator
            val some = selectedOn(page = 1, pages = 4, text = text, range = 17..20).locator
            val page = PagePlace(page = 3).toLocator(pages = 4, MediaType.PDF)

            val drawn =
                pageHighlightsOf(
                    listOf(
                        HighlightRow("a", ishmael, HighlightColour.Sage, "", page = 2, null),
                        HighlightRow("b", some, HighlightColour.Slate, "Who?", page = 2, null),
                        HighlightRow("c", page, HighlightColour.Seal, "", page = 4, null),
                    )
                )

            assertEquals(setOf(1), drawn.keys)
            assertEquals(
                listOf(
                    PageHighlight("a", text.boxesOf(8..14), HighlightColour.Sage, noted = false),
                    PageHighlight("b", text.boxesOf(17..20), HighlightColour.Slate, noted = true),
                ),
                drawn[1],
            )
        }
}
