package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.BookDetails
import io.github.frankgrobbelaar.kendai.library.BookFormat
import java.io.File
import java.nio.charset.Charset
import org.junit.Assert.assertEquals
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
