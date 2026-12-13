package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.BookDetails
import io.github.frankgrobbelaar.kendai.library.BookFormat
import java.io.File
import java.nio.charset.Charset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The library shows a document by the title its book has, before it's converted. */
@RunWith(RobolectricTestRunner::class)
class DocumentTitlesTest {
    @get:Rule val folder = TemporaryFolder()

    private fun file(name: String, bytes: ByteArray): File =
        File(folder.newFolder(), name).apply { writeBytes(bytes) }

    /** Says the library and the book both call [file] [title]. */
    private fun assertCalled(title: String, file: File) {
        val format = checkNotNull(BookFormat.of(file.name))
        val book =
            if (format == BookFormat.Markdown) DocumentConverter.readMarkdown(file)
            else DocumentConverter.readHtml(file)
        assertEquals("The book", title, book.details.title)
        assertEquals("The library", title, BookDetails.read(file, format).details.title)
    }

    /** Says the library calls [file] what its book does. */
    private fun assertSameTitle(file: File) {
        val book = DocumentConverter.readMarkdown(file)
        val format = checkNotNull(BookFormat.of(file.name))
        assertEquals(book.details.title, BookDetails.read(file, format).details.title)
    }

    @Test
    fun `a saved page written on one line has the same title in the library as in the book`() {
        val page =
            "<!DOCTYPE html>\n<html><head><title>Saved page</title></head><body>" +
                "<p>Words of the page.</p>".repeat(1_000) +
                "</body></html>"

        assertCalled("Saved page", file("Saved.html", page.toByteArray()))
    }

    @Test
    fun `a document that isn't UTF-8 past its start has the same title in the library as in the book`() {
        val windows = Charset.forName("windows-1252")
        val start = "# Café guide\n\n" + "Words.\n".repeat(3_000)
        val rest = "Crème brûlée, à la française.\n".repeat(20)

        assertSameTitle(file("Cafe.md", start.toByteArray() + rest.toByteArray(windows)))
    }

    @Test
    fun `front matter longer than the library reads still gives the title its key says`() {
        val notes = (1..20_000).joinToString("\n") { "  - note $it, written at some length" }
        val markdown =
            listOf(
                    "---",
                    "title: Long front",
                    "# A comment",
                    "notes:",
                    notes,
                    "---",
                    "",
                    "# Heading",
                )
                .joinToString("\n", postfix = "\n")

        assertCalled("Long front", file("Front.md", markdown.toByteArray()))
    }

    @Test
    fun `front matter still open where the library stops reading, which never closes, is none`() {
        val notes = (1..20_000).joinToString("\n") { "  - note $it, written at some length" }
        val markdown =
            listOf("---", "title: Not front", "# Heading", "notes:", notes)
                .joinToString("\n", postfix = "\n")

        assertCalled("Heading", file("Open.md", markdown.toByteArray()))
    }

    @Test
    fun `the library reads a title in little memory, however many items or links it starts with`() {
        val documents =
            listOf(
                "- a\n".repeat(66_000),
                listOf(
                        "# Links",
                        "[a]: <https://example.com/${"x".repeat(8_000)}>",
                        "[a] ".repeat(1_800),
                        "Words. ".repeat(37_000),
                    )
                    .joinToString("\n\n"),
            )
        // Classes are loaded, and Robolectric's made, on the first read.
        BookDetails.read(file("First.md", "# First".toByteArray()), BookFormat.Markdown)

        for (markdown in documents) {
            val file = file("Big.md", markdown.toByteArray())
            val allocated = allocatedBy { BookDetails.read(file, BookFormat.Markdown) }

            assertTrue("$allocated bytes", allocated < MOST_BYTES_FOR_A_TITLE)
        }
    }

    @Test
    fun `the library reads a title in memory in step with the file, however much its links say`() {
        val uses = "\n\n" + "[a] ".repeat(2_000)
        val quotes = "\"".repeat(8_000)
        val documents =
            listOf(
                "# Links\n\n[a]: <https://example.com/${"&".repeat(8_000)}>$uses",
                "# Links\n\n[a]: <https://example.com/> '$quotes'$uses",
            )
        // Classes are loaded, and Robolectric's made, on the first read.
        BookDetails.read(file("First.md", "# First".toByteArray()), BookFormat.Markdown)

        for (markdown in documents) {
            val file = file("Links.md", markdown.toByteArray())
            val allocated = allocatedBy { BookDetails.read(file, BookFormat.Markdown) }

            assertTrue("$allocated bytes", allocated < MOST_BYTES_FOR_A_TITLE)
        }
    }

    @Test
    fun `a heading's link defined past where the library stops counting still names the book`() {
        // More items than the library makes a page of for a title, then the link's definition.
        val markdown = buildString {
            appendLine("# [Kendai][k]")
            appendLine()
            repeat(TITLE_ITEMS) { appendLine("- a") }
            appendLine()
            appendLine("[k]: https://example.com")
        }

        assertCalled("Kendai", file("Guide.md", markdown.toByteArray()))
    }

    @Test
    fun `lines that end in carriage returns alone give the library the title they give the book`() {
        val markdown = "# Starfall\r\r" + "- a\r".repeat(TITLE_ITEMS)

        assertCalled("Starfall", file("Notes.md", markdown.toByteArray()))
    }

    @Test
    fun `a heading cut short where the library stops reading isn't its title, however lines end`() {
        // A long line, then a heading the library's 256 KB end in the middle of.
        val markdown = "a".repeat(LIBRARY_READS - HEADING_BEFORE_END) + "\r# Starfall Tactics\r"

        val library =
            BookDetails.read(file("Notes.md", markdown.toByteArray()), BookFormat.Markdown)

        assertEquals("Notes", library.details.title)
    }

    @Test
    fun `Markdown's title is the same in the library as in the book, however it's written`() {
        val mark = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val windows = Charset.forName("windows-1252")

        val marked =
            """
            ---
            title: Behind a mark
            ---

            # Heading
            """
                .trimIndent()
        val cafe =
            """
            # Café guide

            Crème.
            """
                .trimIndent()
        val setext =
            """
            Underlined
            ==========

            Words.
            """
                .trimIndent()
        assertCalled("Behind a mark", file("Marked.md", mark + marked.toByteArray()))
        assertCalled("Café guide", file("Cafe.md", cafe.toByteArray(windows)))
        assertCalled("Underlined", file("Setext.md", setext.toByteArray()))
    }

    @Test
    fun `an HTML page's title is the same in the library as in the book, however it's written`() {
        val words = "word ".repeat(2_000)
        val japanese =
            """<html><head><meta charset="Shift_JIS"><title>日本語の本</title></head>""" +
                "<body><p>x</p></body></html>"

        assertCalled("日本語の本", file("Book.html", japanese.toByteArray(Charset.forName("Shift_JIS"))))
        assertCalled(
            "word ".repeat(40).trimEnd() + "…",
            file(
                "Long.html",
                "<html><head><title>$words</title></head><body></body></html>".toByteArray(),
            ),
        )
        assertCalled(
            "First",
            file(
                "Empty.xhtml",
                "<html><head><title/></head><body><h1>First</h1></body></html>".toByteArray(),
            ),
        )
    }
}

/** The most memory the library takes to read the title of a document of a few kilobytes. */
private const val MOST_BYTES_FOR_A_TITLE = 32L * 1024 * 1024

/** More list items than the library makes a page of for a title, in less than it reads. */
private const val TITLE_ITEMS = 60_000

/** How much of a bigger document the library reads for its title, and how far before its end. */
private const val LIBRARY_READS = 256 * 1024
private const val HEADING_BEFORE_END = 14
