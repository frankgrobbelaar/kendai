package io.github.frankgrobbelaar.kendai.library

import io.github.frankgrobbelaar.kendai.books.pdfTitleOf
import io.github.frankgrobbelaar.kendai.files.CountingSource
import io.github.frankgrobbelaar.kendai.files.FileSource
import io.github.frankgrobbelaar.kendai.files.ReadAhead
import io.github.frankgrobbelaar.kendai.files.Source
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.coroutines.cancellation.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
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
            Details("Moby-Dick", "Herman Melville", "Sea stories", 2.0, "2", language = "en"),
            found.details,
        )
        assertArrayEquals(Samples.PNG, found.cover)
    }

    @Test
    fun `a book's description is read as plain text, its paragraphs apart, with its language`() {
        val epub =
            Samples.epub(
                file("moby.epub"),
                description =
                    "&lt;div&gt;&lt;p&gt;A  whale.&lt;/p&gt;&lt;p&gt;A captain." +
                        "&lt;br/&gt;A sea.&lt;/p&gt;&lt;/div&gt;",
            )
        val fb2 =
            Samples.fb2(
                file("fear.fb2"),
                more =
                    """<annotation><p>Holmes,
                      again.</p><p><emphasis>Fear</emphasis>.</p><image l:href="#inside.png"/>
                    </annotation><lang>en</lang>""",
            )
        val comic =
            Samples.cbz(
                file("nemo.cbz"),
                more = "<Summary>Dreams.\nMore dreams.</Summary><LanguageISO>en</LanguageISO>",
            )

        val details =
            listOf(epub to BookFormat.Epub, fb2 to BookFormat.Fb2, comic to BookFormat.Cbz)
        assertEquals(
            listOf(
                paragraphs("A whale.", "A captain.", "A sea.") to "en",
                "Holmes, again.\n\nFear." to "en",
                "Dreams.\n\nMore dreams." to "en",
            ),
            details.map { (book, format) ->
                with(BookDetails.read(book, format).details) { description to language }
            },
        )
        // The FB2's cover is still its coverpage's picture, not the annotation's.
        assertArrayEquals(Samples.PNG, BookDetails.read(fb2, BookFormat.Fb2).cover)
    }

    private fun paragraphs(vararg them: String) = them.joinToString("\n\n")

    @Test
    fun `a description written with HTML's elements in it is read whole, as its text`() {
        val epub =
            Samples.epub(file("moby.epub"), description = "<p xmlns=\"\">Call me</p> Ishmael.")

        assertEquals(
            "Call me Ishmael.",
            BookDetails.read(epub, BookFormat.Epub).details.description,
        )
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
            Details(
                "The Valley of Fear",
                "Arthur Conan Doyle",
                "Sherlock Holmes",
                4.0,
                "4",
                authors = listOf(Author("Arthur Conan Doyle", sortName = "Doyle, Arthur Conan")),
            ),
            found.details,
        )
        assertArrayEquals(Samples.PNG, found.cover)
    }

    @Test
    fun `an EPUB names every author once, with the names it gives to sort them by`() {
        val creators =
            """<dc:creator opf:file-as="Doyle, Arthur Conan">Arthur Conan Doyle</dc:creator>
            <dc:creator id="bell">Joseph  Bell </dc:creator>
            <meta refines="#bell" property="file-as">Bell, Joseph</meta>
            <dc:creator>ARTHUR CONAN   doyle</dc:creator>
            <dc:creator> </dc:creator>"""
        val epub = Samples.epub(file("study.epub"), creators = creators)

        val details = BookDetails.read(epub, BookFormat.Epub).details

        // The first stays the author the library shows, as it was.
        assertEquals("Arthur Conan Doyle", details.author)
        assertEquals(
            listOf(
                Author("Arthur Conan Doyle", "Doyle, Arthur Conan"),
                Author("Joseph Bell", "Bell, Joseph"),
            ),
            details.authors,
        )
    }

    @Test
    fun `an FB2 names every author, sorted by their last names where they have them`() {
        val authors =
            "<author><first-name>Arkady</first-name><last-name>Strugatsky</last-name></author>" +
                "<author><first-name>Boris</first-name><last-name>Strugatsky</last-name></author>" +
                "<author><first-name>Homer</first-name></author>" +
                "<author><nickname>anon</nickname></author>"
        val fb2 = Samples.fb2(file("picnic.fb2"), title = "Roadside Picnic", authors = authors)
        val prutkov = "<author><nickname>Kozma Prutkov</nickname></author>"
        val fruits =
            Samples.fb2(file("fruits.fb2"), title = "Fruits of Reflection", authors = prutkov)

        val details = BookDetails.read(fb2, BookFormat.Fb2).details

        assertEquals("Arkady Strugatsky", details.author)
        assertEquals(
            listOf(
                Author("Arkady Strugatsky", "Strugatsky, Arkady"),
                Author("Boris Strugatsky", "Strugatsky, Boris"),
                Author("Homer"),
                // One with no name but the one they write under is known by that.
                Author("anon"),
            ),
            details.authors,
        )
        assertEquals("Kozma Prutkov", BookDetails.read(fruits, BookFormat.Fb2).details.author)
    }

    @Test
    fun `an EPUB's authors are the creators who wrote it, not those who translated or drew it`() {
        // EPUB 2 gives a creator's role with it, EPUB 3 in metas refining it, as many as it has.
        val epub2 =
            """<dc:creator opf:role="trl">Constance Garnett</dc:creator>
            <dc:creator opf:role="aut">Fyodor Dostoevsky</dc:creator>"""
        val epub3 =
            """<dc:creator id="writer">Fyodor Dostoevsky</dc:creator>
            <meta refines="#writer" property="role" scheme="marc:relators">aut</meta>
            <dc:creator id="translator">Constance Garnett</dc:creator>
            <meta refines="#translator" property="role" scheme="marc:relators">trl</meta>
            <dc:creator id="artist">Edward Gorey</dc:creator>
            <meta refines="#artist" property="role" scheme="marc:relators">ill</meta>
            <meta refines="#artist" property="role" scheme="marc:relators">aut</meta>"""
        // An anthology may name only its editors: they're its authors then.
        val editors =
            """<dc:creator opf:role="edt">Ellen Datlow</dc:creator>
            <dc:creator opf:role="edt">Terri Windling</dc:creator>"""

        fun authorsOf(creators: String) =
            BookDetails.read(Samples.epub(file("book.epub"), creators = creators), BookFormat.Epub)
                .details
                .let { it.author to it.authors.map(Author::name) }

        assertEquals("Fyodor Dostoevsky" to listOf("Fyodor Dostoevsky"), authorsOf(epub2))
        assertEquals(
            "Fyodor Dostoevsky" to listOf("Fyodor Dostoevsky", "Edward Gorey"),
            authorsOf(epub3),
        )
        assertEquals(
            "Ellen Datlow" to listOf("Ellen Datlow", "Terri Windling"),
            authorsOf(editors),
        )
    }

    @Test
    fun `a whole number written with decimals is kept as the whole number it is`() {
        // As Calibre writes every number.
        val metas =
            """<dc:creator>Arthur Conan Doyle</dc:creator>
            <meta property="belongs-to-collection" id="holmes">Sherlock Holmes</meta>
            <meta property="collection-type" refines="#holmes">series</meta>
            <meta property="group-position" refines="#holmes">5.0</meta>"""
        val epub = Samples.epub(file("hound.epub"), creators = metas)

        val details = BookDetails.read(epub, BookFormat.Epub).details

        assertEquals("Sherlock Holmes" to "5", details.series to details.seriesNumber)
        assertEquals(5.0, checkNotNull(details.seriesIndex), 0.0)
        assertEquals(
            listOf("7", "2", "-1", "1.5", "10.05", "1A", "2.0A", "Annual"),
            listOf(" 7.00 ", "2,0", "-1.0", "1.5", "10.05", "1A", "2.0A", "Annual").map {
                seriesNumberOf(it)
            },
        )
    }

    @Test
    fun `a comic's writers are parted by commas, and its number is kept as it writes it`() {
        val cbz =
            Samples.cbz(file("saga.cbz"), writer = "Brian K. Vaughan, Fiona Staples", number = "1A")

        val details = BookDetails.read(cbz, BookFormat.Cbz).details

        assertEquals("Brian K. Vaughan, Fiona Staples", details.author)
        assertEquals(listOf(Author("Brian K. Vaughan"), Author("Fiona Staples")), details.authors)
        assertEquals(null to "1A", details.seriesIndex to details.seriesNumber)
    }

    @Test
    fun `a PDF's authors are parted by semicolons, as its commas can part a surname`() {
        assertEquals(
            listOf(Author("Doyle, Arthur Conan"), Author("Joseph Bell")),
            authorsIn(" Doyle, Arthur Conan ;Joseph Bell; ;joseph bell", PDF_AUTHORS),
        )
        // Any other book's one author is the whole line.
        assertEquals(listOf(Author("Smith; Jones")), authorsIn("Smith; Jones"))
        assertEquals(emptyList<Author>(), authorsIn("  "))
    }

    @Test
    fun `a PDF's authors listed with commas or and are each one, if each is a whole name`() {
        fun authors(line: String) = authorsIn(line, PDF_AUTHORS).map { it.name }

        assertEquals(
            listOf("Neil Gaiman", "Terry Pratchett"),
            authors("Neil Gaiman and Terry Pratchett"),
        )
        assertEquals(
            listOf("Jane Austen", "Charlotte Brontë", "Emily Brontë"),
            authors("Jane Austen, Charlotte Brontë, & Emily Brontë"),
        )
        // A surname before the rest of a name, and names that hold "and", are one author, as are
        // two parted by a comma alone, a name and what its person is too.
        assertEquals(listOf("Doyle, Arthur Conan"), authors("Doyle, Arthur Conan"))
        assertEquals(listOf("Le Guin, Ursula K."), authors("Le Guin, Ursula K."))
        assertEquals(listOf("Le Guin, Ursula Kroeber"), authors("Le Guin, Ursula Kroeber"))
        assertEquals(
            listOf("García Márquez, Gabriel José"),
            authors("García Márquez, Gabriel José"),
        )
        assertEquals(listOf("Jane Doe, Product Manager"), authors("Jane Doe, Product Manager"))
        assertEquals(listOf("Simon and Garfunkel"), authors("Simon and Garfunkel"))
        assertEquals(
            listOf("Department of Health and Social Care"),
            authors("Department of Health and Social Care"),
        )
        // Semicolons part them as ever, commas or not.
        assertEquals(
            listOf("Gaiman, Neil", "Pratchett, Terry"),
            authors("Gaiman, Neil; Pratchett, Terry"),
        )
    }

    @Test
    fun `a book read again gives its details alone, or nothing where it can't be read`() {
        val epub = Samples.epub(file("moby.epub"))
        val broken = Samples.text(file("Broken.epub"), "this is not a zip")

        val again = FileSource(epub).use { BookDetails.readAgain(it, epub.name, BookFormat.Epub) }
        val none =
            FileSource(broken).use { BookDetails.readAgain(it, broken.name, BookFormat.Epub) }

        assertEquals(BookDetails.read(epub, BookFormat.Epub).details, again)
        assertNull(none)
    }

    @Test
    fun `what a book says of itself has its description, language and a comic's pages`() {
        val epub = Samples.epub(file("moby.epub"), description = "A whale.")
        val comic =
            Samples.cbz(
                file("nemo.cbz"),
                more = "<Summary>Dreams.</Summary><LanguageISO>en</LanguageISO>",
            )
        val broken = Samples.text(file("Broken.epub"), "this is not a zip")

        fun about(book: File, format: BookFormat) =
            FileSource(book).use { BookDetails.aboutOf(it, book.name, format) }

        assertEquals(About("A whale.", "en"), about(epub, BookFormat.Epub))
        // Its pictures, but for a Mac's leftovers, as its reader counts them.
        assertEquals(About("Dreams.", "en", pages = 2), about(comic, BookFormat.Cbz))
        // A ZIP's pages are counted from its list of files, wherever it is, a server's too.
        val onServer =
            ReadAhead(CountingSource(comic.readBytes())).use {
                BookDetails.aboutOf(it, comic.name, BookFormat.Cbz)
            }
        assertEquals(2, onServer?.pages)
        assertNull(about(broken, BookFormat.Epub))
    }

    @Test
    fun `a comic's pages that can't be counted leave its description and language`() {
        val comic =
            Samples.cbz(
                file("nemo.cbz"),
                more = "<Summary>Dreams.</Summary><LanguageISO>en</LanguageISO>",
            )
        var gone = false
        val file = FileSource(comic)
        // Its card taken out once its details are read.
        val source =
            object : Source by file {
                override fun read(position: Long, into: ByteArray, at: Int, length: Int): Int {
                    if (gone) throw IOException("The card was taken out")
                    return file.read(position, into, at, length)
                }
            }

        val about = source.use {
            BookDetails.aboutOf(it, comic.name, BookFormat.Cbz) { gone = true }
        }

        assertEquals(About("Dreams.", "en"), about)
    }

    @Test
    fun `what a book says of itself stops being read once it's no longer wanted`() {
        val comic = Samples.cbz(file("nemo.cbz"))

        assertThrows(CancellationException::class.java) {
            FileSource(comic).use {
                BookDetails.aboutOf(it, comic.name, BookFormat.Cbz) {
                    throw CancellationException("Details closed")
                }
            }
        }
    }

    @Test
    fun `a comic in an archive read front to back has its pages counted once it's opened`() {
        // A tar's header says what it is 257 bytes in.
        val tar =
            file("Nemo.cbt").apply {
                writeBytes(ByteArray(1024).also { "ustar".toByteArray().copyInto(it, 257) })
            }

        assertNull(FileSource(tar).use { ComicDetails.pagesOf(it) })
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
    fun `a comic's ComicInfo is read in the encoding it says it's in, or else in UTF-8`() {
        val info = "<ComicInfo><Title>Rêverie</Title></ComicInfo>"
        val written =
            mapOf(
                "latin1" to
                    """<?xml version="1.0" encoding="ISO-8859-1"?>$info"""
                        .toByteArray(Charsets.ISO_8859_1),
                "utf16" to
                    """<?xml version="1.0" encoding="UTF-16"?>$info""".toByteArray(Charsets.UTF_16),
                "undeclared" to """<?xml version="1.0"?>$info""".toByteArray(),
                // An encoding Android doesn't know, and UTF-8 that says it's UTF-16, are read as
                // UTF-8, as most are.
                "unknown" to """<?xml version="1.0" encoding="ANSI"?>$info""".toByteArray(),
                "mislabelled" to """<?xml version="1.0" encoding="utf-16"?>$info""".toByteArray(),
            )
        for ((name, bytes) in written) {
            val comic = file("$name.cbz")
            ZipOutputStream(comic.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("ComicInfo.xml"))
                zip.write(bytes)
                zip.closeEntry()
            }

            val details = BookDetails.read(comic, BookFormat.Cbz).details

            assertEquals(name, "Rêverie", details.title)
        }
    }

    @Test
    fun `a comic's ComicInfo in Windows' letters, saying none or UTF-8, keeps its accents`() {
        val info =
            "<ComicInfo><Title>Café Latín</Title><Series>Flâneur</Series>" +
                "<Summary>Résumé kept</Summary><Writer>Ana Muñoz</Writer><Manga>No</Manga></ComicInfo>"
        val written =
            mapOf(
                "undeclared" to info,
                "mislabelled" to """<?xml version="1.0" encoding="UTF-8"?>$info""",
            )
        for ((name, xml) in written) {
            val comic = file("$name.cbz")
            ZipOutputStream(comic.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("ComicInfo.xml"))
                zip.write(xml.toByteArray(charset("windows-1252")))
                zip.closeEntry()
            }

            val details = BookDetails.read(comic, BookFormat.Cbz).details

            assertEquals(name, "Café Latín", details.title)
            assertEquals(name, "Ana Muñoz", details.author)
            assertEquals(name, "Flâneur", details.series)
            assertEquals(name, "Résumé kept", details.description)
        }
    }

    @Test
    fun `a comic's ComicInfo in UTF-16 still names its front cover`() {
        val front = """<Pages><Page Image="1" Type="FrontCover"/></Pages>"""
        val comic = Samples.cbz(file("nemo.cbz"), more = front, encoding = Charsets.UTF_16)

        val found = BookDetails.read(comic, BookFormat.Cbz)

        assertEquals("Little Nemo 1", found.details.title)
        // The second page, in page order.
        assertArrayEquals(byteArrayOf(1, 2, 3), found.cover)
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

            // A record for each author.
            assertEquals(
                Details(
                    "A Tale of Two Cities",
                    author = "Charles Dickens",
                    authors = listOf(Author("Charles Dickens"), Author("Hablot K. Browne")),
                ),
                found.details,
            )
            assertArrayEquals(Samples.PNG, found.cover)
        }
        val two = BookDetails.read(file("Two.azw3"), BookFormat.Azw3)
        assertEquals(Details("Two Files", author = "Ada Lovelace", language = "fr"), two.details)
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
