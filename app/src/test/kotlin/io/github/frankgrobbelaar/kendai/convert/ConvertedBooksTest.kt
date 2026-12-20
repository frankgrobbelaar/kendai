package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.jobs.FakeConverter
import io.github.frankgrobbelaar.kendai.library.BookFormat
import java.io.File
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ConvertedBooksTest {
    @get:Rule val temporary = TemporaryFolder()

    private val converter = FakeConverter()
    private var now = 1_000L
    private val kept by lazy { temporary.newFolder("converted") }
    private val books by lazy { ConvertedBooks(kept, converter, clock = { now }) }

    private fun book(name: String, text: String = name) =
        File(temporary.root, name).apply { writeText(text) }

    @Test
    fun `a book is converted once, then opens from what was kept`() = runTest {
        val valley = book("Valley.fb2")

        val first = books.epubOf(valley, "valley")
        val again = books.epubOf(valley, "valley")

        assertEquals(first, again)
        assertEquals("EPUB of Valley.fb2", first.readText())
        assertEquals(listOf("Valley.fb2"), converter.converted)
        assertTrue(books.converts(BookFormat.Fb2))
    }

    @Test
    fun `a guide read as a book is converted from its words once, then opens from what was kept`() =
        runTest {
            val guide = book("Starfall.txt")
            val words = book("Starfall.utf8")

            val first = books.bookOf(guide, words, Charsets.UTF_8, "starfall")
            val again = books.bookOf(guide, words, Charsets.UTF_8, "starfall")

            assertEquals(first, again)
            assertEquals("Book of Starfall.txt, from Starfall.utf8 in UTF-8", first.readText())
            assertEquals(listOf("Starfall.txt"), converter.converted)
        }

    @Test
    fun `converting a book says how far it's got, and opening the one kept says nothing`() =
        runTest {
            val valley = book("Valley.fb2")
            val converting = mutableListOf<Float>()
            val kept = mutableListOf<Float>()

            books.epubOf(valley, "valley") { converting += it }
            books.epubOf(valley, "valley") { kept += it }

            assertEquals(listOf(0.5f, 1f), converting)
            assertEquals(emptyList<Float>(), kept)
        }

    @Test
    fun `only the books read last are kept`() = runTest {
        val epubs =
            (1..6).map { number ->
                now += 1_000
                books.epubOf(book("$number.fb2"), "book-$number")
            }

        assertFalse(epubs.first().exists())
        assertTrue(epubs.drop(1).all { it.isFile })
        assertEquals(5, kept.listFiles().orEmpty().count { it.name.endsWith(".epub") })
    }

    @Test
    fun `a book that can't be converted says why, and leaves nothing behind`() = runTest {
        try {
            books.epubOf(book("Bad.fb2", text = "bad"), "bad")
            fail("A damaged book converted")
        } catch (e: ConvertException) {
            assertEquals(ConvertFailure.Damaged, e.why)
        }

        assertTrue(kept.listFiles().orEmpty().isEmpty())
    }
}
