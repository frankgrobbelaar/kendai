package io.github.frankgrobbelaar.kendai.library

import io.github.frankgrobbelaar.kendai.books.pdfTitleOf
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class BookDetailsTest {
    @get:Rule val folder = TemporaryFolder()

    private fun file(name: String) = File(folder.root, name)

    @Test
    fun `an EPUB gives its title, author, series and cover`() {
        val found = BookDetails.read(Samples.epub(file("moby.epub")), BookFormat.Epub)

        assertEquals(
            Details("Moby-Dick", "Herman Melville", "Sea stories", 2.0, "2"),
            found.details,
        )
        assertArrayEquals(Samples.PNG, found.cover)
    }

    @Test
    fun `an EPUB without a title or cover is named after its file`() {
        val found =
            BookDetails.read(
                Samples.epub(file("the_white_whale.epub"), title = "", cover = null),
                BookFormat.Epub,
            )

        assertEquals("the white whale", found.details.title)
        assertNull(found.cover)
    }

    @Test
    fun `an FB2 gives its details and the cover from its Base64`() {
        val found = BookDetails.read(Samples.fb2(file("valley.fb2")), BookFormat.Fb2)

        assertEquals(
            Details("The Valley of Fear", "Arthur Conan Doyle", "Sherlock Holmes", 4.0, "4"),
            found.details,
        )
        assertArrayEquals(Samples.PNG, found.cover)
    }

    @Test
    fun `a comic's first page is its cover, in page order, and ComicInfo names it`() {
        val found = BookDetails.read(Samples.cbz(file("nemo.cbz")), BookFormat.Cbz)

        assertEquals(
            Details("Little Nemo 1", "Winsor McCay", "Little Nemo", 1.0, "1"),
            found.details,
        )
        assertArrayEquals(Samples.PNG, found.cover)
    }

    @Test
    fun `a comic called a CBR that's really a ZIP is read as one`() {
        val found = BookDetails.read(Samples.cbz(file("nemo.cbr")), BookFormat.Cbr)

        assertEquals("Little Nemo 1", found.details.title)
        assertArrayEquals(Samples.PNG, found.cover)
    }

    @Test
    fun `a comic without ComicInfo is named after its file`() {
        val found =
            BookDetails.read(Samples.cbz(file("little_nemo.cbz"), plain = true), BookFormat.Cbz)

        assertEquals(Details("little nemo"), found.details)
        assertArrayEquals(Samples.PNG, found.cover)
    }

    @Test
    fun `a PDF or a comic that isn't one is named after its file`() {
        val pdf = Samples.text(file("Taxes 2025.pdf"), "not really a PDF")
        val comic = Samples.text(file("Nemo.cb7"), "not really a comic")

        assertEquals(Details("Taxes 2025"), BookDetails.read(pdf, BookFormat.Pdf).details)
        assertEquals(Details("Nemo"), BookDetails.read(comic, BookFormat.Cb7).details)
    }

    @Test
    fun `a PDF's own title is kept unless it only names a file`() {
        assertEquals("Router manual", pdfTitleOf(" Router manual "))
        assertNull(pdfTitleOf("Microsoft Word - manual.docx"))
        assertNull(pdfTitleOf("untitled"))
        assertNull(pdfTitleOf(""))
        assertNull(pdfTitleOf(null))
    }

    @Test
    fun `a text guide's first lines become its cover, cut to fit`() {
        val guide =
            Samples.text(
                file("starfall.txt"),
                """
                STARFALL TACTICS WALKTHROUGH, VERSION 1.2


                [WLK01] The beginning
                """
                    .trimIndent() + "\n",
            )

        val found = BookDetails.read(guide, BookFormat.Txt)

        assertEquals("starfall", found.details.title)
        assertEquals("STARFALL TACTICS WALKTHROUGH\n[WLK01] The beginning", found.details.excerpt)
    }

    @Test
    fun `Markdown and HTML take their titles from their headings`() {
        val notes = Samples.text(file("notes.md"), "Some words first\n# Speedrun notes\n## Route")
        val manual =
            Samples.text(
                file("manual.html"),
                "<html><head><title>Router &amp; modem manual</title></head></html>",
            )

        assertEquals("Speedrun notes", BookDetails.read(notes, BookFormat.Markdown).details.title)
        assertEquals(
            "Router & modem manual",
            BookDetails.read(manual, BookFormat.Html).details.title,
        )
    }

    @Test
    fun `a Markdown document's front matter gives its title, as the book it opens as has`() {
        val note =
            Samples.text(
                file("note.md"),
                """
                ---
                title: "My note"
                date: 2026-12-09
                ---
                # Walkthrough
                """
                    .trimIndent(),
            )

        assertEquals("My note", BookDetails.read(note, BookFormat.Markdown).details.title)
    }

    @Test
    fun `a Kindle book gives its details and cover from its headers, even locked`() {
        KindleSamples.mobi(file("Tale.mobi"))
        KindleSamples.mobi(file("Locked.azw"), encryption = 2)
        KindleSamples.azw3(file("Two.azw3"))

        for (name in listOf("Tale.mobi", "Locked.azw")) {
            val found = BookDetails.read(file(name), checkNotNull(BookFormat.of(name)))

            assertEquals(Details("A Tale of Two Cities", author = "Charles Dickens"), found.details)
            assertArrayEquals(Samples.PNG, found.cover)
        }
        val two = BookDetails.read(file("Two.azw3"), BookFormat.Azw3)
        assertEquals(Details("Two Files", author = "Ada Lovelace"), two.details)
        assertArrayEquals(Samples.PNG, two.cover)
    }

    @Test
    fun `a Kindle book's thumbnail stands in for its cover, and a cover that isn't a picture is none`() {
        KindleSamples.azw3(file("Thumbnail.azw3"), listOf(KindleRecords.number(202, 0)))
        // The record after the picture is the font.
        KindleSamples.azw3(file("Font.azw3"), listOf(KindleRecords.number(201, 1)))

        val thumbnail = BookDetails.read(file("Thumbnail.azw3"), BookFormat.Azw3)
        val font = BookDetails.read(file("Font.azw3"), BookFormat.Azw3)

        assertEquals(Details("Thumbnail"), thumbnail.details)
        assertArrayEquals(Samples.PNG, thumbnail.cover)
        assertNull(font.cover)
    }

    @Test
    fun `a damaged book still joins the library, named after its file`() {
        val broken = Samples.text(file("Broken Book.epub"), "this is not a zip")

        val found = BookDetails.read(broken, BookFormat.Epub)

        assertEquals(Details("Broken Book"), found.details)
        assertNull(found.cover)
    }

    @Test
    fun `a title from a file's name loses its extension and underscores`() {
        assertEquals("The Tale of Genji", BookDetails.titleFromName("The_Tale__of Genji.epub"))
        assertEquals(".epub", BookDetails.titleFromName(".epub"))
    }
}
