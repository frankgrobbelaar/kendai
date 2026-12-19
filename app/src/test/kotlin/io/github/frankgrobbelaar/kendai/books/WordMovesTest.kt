package io.github.frankgrobbelaar.kendai.books

import io.github.frankgrobbelaar.kendai.library.Samples
import io.github.frankgrobbelaar.kendai.places.PagePlace
import io.github.frankgrobbelaar.kendai.places.toLocator
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

@RunWith(RobolectricTestRunner::class)
class WordMovesTest {
    @get:Rule val folder = TemporaryFolder()

    private suspend fun book(vararg chapters: String): Publication {
        val file = Samples.epub(File(folder.root, "Moby-Dick.epub"), chapters = chapters.toList())
        val opening = BookOpener(RuntimeEnvironment.getApplication()).open(file.path)
        return (opening as Opening.Ready).book
    }

    /** Words highlighted on [page] of a PDF of [pages], from its top. */
    private fun highlighted(words: String, page: Int, pages: Int = 4): Locator {
        val place = PagePlace(page).toLocator(pages, MediaType.PDF)
        return place.copy(
            locations =
                place.locations.copy(progression = 0.0, totalProgression = page.toDouble() / pages),
            text = Locator.Text(highlight = words),
        )
    }

    @Test
    fun `a highlight goes to its words in the chapter they went to, quoted as the page has them`() =
        runTest {
            val book =
                book(
                    "<p>Call me Ishmael.</p>",
                    "<p>Some years ago, never mind how long precisely, having\nlittle money.</p>",
                )
            val moves = WordMoves.of(book)

            val moved = moves.highlight(highlighted("having little money", page = 3))

            assertEquals(book.readingOrder[1].url(), moved.href)
            assertEquals("having\nlittle money", moved.text.highlight)
            assertEquals("Some years ago, never mind how long precisely, ", moved.text.before)
            assertEquals(".", moved.text.after)
            assertEquals(47.0 / 67, moved.locations.progression!!, 1e-9)
            assertEquals(39..55, moves.letters(moved, were = 3..20))
            book.close()
        }

    @Test
    fun `words found more than once go to the find nearest as far through the book`() = runTest {
        val book = book("<p>Call me Ishmael.</p>", "<p>Ishmael went to sea.</p>")
        val moves = WordMoves.of(book)

        val early = moves.highlight(highlighted("ishmael", page = 0))
        val late = moves.highlight(highlighted("ishmael", page = 3))

        assertEquals(book.readingOrder.map { it.url() }, listOf(early.href, late.href))
        book.close()
    }

    @Test
    fun `words that aren't in the book stay on their page, with their letters`() = runTest {
        val book = book("<p>Call me Ishmael.</p>")
        val moves = WordMoves.of(book)
        val highlight = highlighted("a chart's label", page = 1)

        assertSame(highlight, moves.highlight(highlight))
        assertEquals(3..9, moves.letters(highlight, were = 3..9))
        book.close()
    }
}
