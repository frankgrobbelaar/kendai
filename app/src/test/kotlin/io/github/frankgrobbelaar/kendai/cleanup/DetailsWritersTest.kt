package io.github.frankgrobbelaar.kendai.cleanup

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDMetadata
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import io.github.frankgrobbelaar.kendai.library.Author
import io.github.frankgrobbelaar.kendai.library.BookDetails
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.Details
import io.github.frankgrobbelaar.kendai.library.Samples
import io.github.frankgrobbelaar.kendai.library.strictDecoder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
// Android's own pictures, as a cover is measured as it's written.
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DetailsWritersTest {
    @get:Rule val folder = TemporaryFolder()

    private fun file(name: String) = File(folder.root, name)

    /** A JPEG's first bytes, all a cover needs to be kept as one. */
    private val jpeg = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2)

    private fun picture(bytes: ByteArray) =
        NewCover.Picture(file("picked").apply { writeBytes(bytes) }.path)

    @Test
    fun `an EPUB's new details read back, its other files as they were stored`() {
        val epub = Samples.epub(file("moby.epub"))
        val out = file("new.epub")

        EpubDetailsWriter.write(
            epub,
            NewDetails("The Whale", "H. Melville", NewSeries("Whaling", "3"), picture(jpeg)),
            out,
        )

        val found = BookDetails.read(out, BookFormat.Epub)
        assertEquals(
            Details("The Whale", "H. Melville", "Whaling", 3.0, "3", language = "en"),
            found.details,
        )
        assertArrayEquals(jpeg, found.cover)
        val before = entriesOf(epub)
        val after = entriesOf(out)
        val added = after.keys - before.keys
        assertEquals(1, added.size)
        assertTrue(added.single().matches(Regex("OEBPS/kendai-cover-[0-9a-f]{8}\\.jpg")))
        for ((name, entry) in before - OPF - "mimetype") assertEquals(name, entry, after[name])
        assertMimetypeFirstAndStored(out)
    }

    @Test
    fun `an EPUB's details that didn't change aren't written`() {
        val epub = Samples.epub(file("moby.epub"))
        val out = file("new.epub")

        EpubDetailsWriter.write(epub, NewDetails(title = "The Whale"), out)

        val opf = String(entriesOf(epub).getValue(OPF).bytes)
        assertEquals(
            opf.replace("<dc:title>Moby-Dick</dc:title>", "<dc:title>The Whale</dc:title>"),
            String(entriesOf(out).getValue(OPF).bytes),
        )
    }

    @Test
    fun `an EPUB's author and series go when they're cleared`() {
        val epub = Samples.epub(file("moby.epub"))
        val out = file("new.epub")

        EpubDetailsWriter.write(epub, NewDetails(author = "", series = NewSeries("")), out)

        val opf = String(entriesOf(out).getValue(OPF).bytes)
        assertFalse(opf.contains("creator"))
        assertFalse(opf.contains("collection"))
        assertFalse(opf.contains("group-position"))
        assertEquals(
            Details("Moby-Dick", language = "en"),
            BookDetails.read(out, BookFormat.Epub).details,
        )
    }

    @Test
    fun `an EPUB's other authors stay if they're named again, and go if they aren't`() {
        val creators =
            lines(
                """<dc:creator id="a">Boulet</dc:creator>""",
                """<meta refines="#a" property="file-as">Boulet</meta>""",
                """<dc:creator id="b">Pénélope Bagieu</dc:creator>""",
                """<meta refines="#b" property="file-as">Bagieu, Pénélope</meta>""",
                """<dc:creator id="c">Lewis Trondheim</dc:creator>""",
                """<dc:creator opf:role="trl">Jane Translator</dc:creator>""",
            )
        val epub = Samples.epub(file("blanche.epub"), title = "Page blanche", creators = creators)
        val out = file("new.epub")
        val others = listOf("Pénélope Bagieu", "Fabien Vehlmann")

        EpubDetailsWriter.write(epub, NewDetails(author = "Boulet", others = others), out)

        assertEquals(
            listOf("Boulet", "Pénélope Bagieu", "Fabien Vehlmann"),
            BookDetails.read(out, BookFormat.Epub).details.authors.map { it.name },
        )
        val opf = String(entriesOf(out).getValue(OPF).bytes)
        // Those named again keep the names they're sorted by; a translator isn't an author.
        assertTrue(opf.contains("""<meta refines="#a" property="file-as">Boulet</meta>"""))
        assertTrue(
            opf.contains("""<meta refines="#b" property="file-as">Bagieu, Pénélope</meta>""")
        )
        assertFalse(opf.contains("Trondheim"))
        assertTrue(opf.contains("Jane Translator"))
    }

    @Test
    fun `an EPUB 2's series and cover are written as its metas have them`() {
        val epub = epub2(file("emma.epub"))
        val out = file("new.epub")

        EpubDetailsWriter.write(
            epub,
            NewDetails(
                author = "J. Austen",
                series = NewSeries("Novels", "2"),
                cover = picture(jpeg),
            ),
            out,
        )

        val opf = String(entriesOf(out).getValue("content.opf").bytes)
        assertTrue(opf.contains("""<dc:creator opf:role="aut">J. Austen</dc:creator>"""))
        assertTrue(opf.contains("""<meta name="calibre:series" content="Novels"/>"""))
        assertTrue(opf.contains("""<meta name="calibre:series_index" content="2"/>"""))
        assertTrue(opf.contains("""<meta name="cover" content="kendai-cover"/>"""))
        assertFalse(opf.contains("cover-image"))
        val found = BookDetails.read(out, BookFormat.Epub)
        assertEquals(Details("Emma", "J. Austen", "Novels", 2.0, "2"), found.details)
        assertArrayEquals(jpeg, found.cover)
    }

    @Test
    fun `an EPUB's cover page shows the new cover, not the old`() {
        val page = """<html><body><p><img src="old.png" alt="Cover"/></p></body></html>"""
        val epub = epub2(file("emma.epub"), page = page)
        val out = file("new.epub")

        EpubDetailsWriter.write(epub, NewDetails(cover = picture(jpeg)), out)

        val shown = String(entriesOf(out).getValue("text.html").bytes)
        assertFalse(shown.contains("old.png"))
        assertTrue(
            shown.matches(Regex("""(?s).*<img src="kendai-cover-[0-9a-f]{8}\.jpg" alt=.*"""))
        )
    }

    /** The page [pagePath] of an EPUB 2 with the old cover, [page], written with a new cover. */
    private fun coverPageAfter(page: String, pagePath: String = "text.html"): String {
        val epub = epub2(file("emma.epub"), page = page, pagePath = pagePath)
        val out = file("new.epub")

        EpubDetailsWriter.write(epub, NewDetails(cover = picture(jpeg)), out)

        return String(entriesOf(out).getValue(pagePath).bytes)
    }

    @Test
    fun `a cover page in a folder is linked to the new cover from there`() {
        val shown =
            coverPageAfter(
                """<html><body><img src="../old.png"/></body></html>""",
                "pages/cover.html",
            )

        assertTrue(
            shown.matches(Regex("""(?s).*<img src="\.\./kendai-cover-[0-9a-f]{8}\.jpg"/>.*"""))
        )
    }

    @Test
    fun `a cover page naming the old cover with percent codes shows the new one`() {
        val shown = coverPageAfter("""<html><body><img src="o%6Cd.png"/></body></html>""")

        assertFalse(shown.contains("o%6Cd"))
        assertTrue(shown.contains("kendai-cover-"))
    }

    @Test
    fun `a cover page's SVG image is linked to the new cover by both its links`() {
        val shown =
            coverPageAfter(
                """<html><body><svg xmlns:xlink="http://www.w3.org/1999/xlink">""" +
                    """<image xlink:href="old.png" href="old.png"/></svg></body></html>"""
            )

        assertFalse(shown.contains("old.png"))
        assertEquals(2, Regex("kendai-cover-").findAll(shown).count())
    }

    @Test
    fun `a cover page showing another picture is left as it was`() {
        val page = """<html><body><img src="other.png"/></body></html>"""

        assertEquals(page, coverPageAfter(page))
    }

    @Test
    fun `a stray percent sign in a link doesn't fail the details being written`() {
        val page = """<html><body><img src="50%.jpg"/></body></html>"""

        assertEquals(page, coverPageAfter(page))
    }

    @Test
    fun `an FB2's blank author clears its names, and one with a shared first name is another`() {
        val authors =
            "<author><first-name>Ursula</first-name><last-name>Le Guin</last-name></author>"
        val fb2 = Samples.fb2(file("valley.fb2"), authors = authors)

        assertEquals("" to "", namesWritten(fb2, ""))
        assertEquals("Ursula Smith" to "Jones", namesWritten(fb2, "Ursula Smith Jones"))
    }

    @Test
    fun `an EPUB 2's stray cover-image goes with its old cover, so the new one shows`() {
        val epub = epub2(file("emma.epub"), oldCover = "cover-image")
        val out = file("new.epub")

        EpubDetailsWriter.write(epub, NewDetails(cover = picture(jpeg)), out)

        val opf = String(entriesOf(out).getValue("content.opf").bytes)
        assertFalse(opf.contains("cover-image"))
        assertArrayEquals(jpeg, BookDetails.read(out, BookFormat.Epub).cover)
    }

    @Test
    fun `an FB2's new details read back`() {
        val fb2 = Samples.fb2(file("valley.fb2"))
        val out = file("new.fb2")

        Fb2DetailsWriter.write(
            fb2,
            NewDetails("The Hound", "A. C. Doyle", NewSeries("Holmes", "5"), picture(jpeg)),
            out,
        )

        val found = BookDetails.read(out, BookFormat.Fb2)
        // Written as a first and a last name, it's sorted by the last.
        assertEquals(
            Details(
                "The Hound",
                "A. C. Doyle",
                "Holmes",
                5.0,
                "5",
                authors = listOf(Author("A. C. Doyle", sortName = "Doyle, A. C.")),
            ),
            found.details,
        )
        assertArrayEquals(jpeg, found.cover)
        val text = out.readText()
        assertTrue(text.contains("<first-name>A. C.</first-name><last-name>Doyle</last-name>"))
        assertTrue(text.contains("<body><section><p>Chapter one.</p></section></body>"))
        // The old cover's picture stays, as the book may show it.
        assertTrue(text.contains("""<binary id="cover.png""""))
    }

    @Test
    fun `an FB2 author's last name keeps the words that start it, as Le Guin's does`() {
        val fb2 = Samples.fb2(file("valley.fb2"))
        val out = file("new.fb2")

        Fb2DetailsWriter.write(fb2, NewDetails(author = "Ursula K. Le Guin"), out)

        val text = out.readText()
        assertTrue(
            text.contains("<first-name>Ursula K.</first-name><last-name>Le Guin</last-name>")
        )
        assertEquals(
            Author("Ursula K. Le Guin", sortName = "Le Guin, Ursula K."),
            BookDetails.read(out, BookFormat.Fb2).details.authors.single(),
        )
        assertEquals("Walter" to "de la Mare", namesWritten(fb2, "Walter de la Mare"))
        // A first name is a word at least, so Le Corbusier's are as they were.
        assertEquals("Le" to "Corbusier", namesWritten(fb2, "Le Corbusier"))
    }

    @Test
    fun `an FB2 author named again keeps the length of their last name`() {
        val authors =
            "<author><first-name>Gabriel</first-name><last-name>García Márquez</last-name></author>"
        val fb2 = Samples.fb2(file("valley.fb2"), authors = authors)

        assertEquals("Gabo" to "García Márquez", namesWritten(fb2, "Gabo García Márquez"))
        // Accents and case don't make another person, so the last name keeps its two words.
        assertEquals("Gabriel" to "Garcia Marquez", namesWritten(fb2, "Gabriel Garcia Marquez"))
        assertEquals("Gabriel" to "garcía márquez", namesWritten(fb2, "Gabriel garcía márquez"))
        assertEquals(
            "Gabriel José" to "García Márquez",
            namesWritten(fb2, "Gabriel José García Márquez"),
        )
        // Someone else is named by the rule.
        assertEquals("Isaac Yudovich" to "Asimov", namesWritten(fb2, "Isaac Yudovich Asimov"))
    }

    /** The first and last names [author] is written into [fb2] with. */
    private fun namesWritten(fb2: File, author: String): Pair<String, String> {
        val out = file("names.fb2")
        Fb2DetailsWriter.write(fb2, NewDetails(author = author), out)
        val text = out.readText()
        fun name(local: String) = text.substringAfter("<$local>").substringBefore("</$local>")
        return name("first-name") to name("last-name")
    }

    @Test
    fun `an FB2's other authors stay if they're named again, and go if they aren't`() {
        val authors =
            "<author><first-name>Arthur</first-name><middle-name>Conan</middle-name>" +
                "<last-name>Doyle</last-name></author>" +
                "<author><first-name>Joseph</first-name><last-name>Bell</last-name>" +
                "<home-page>bell.example</home-page></author>" +
                "<author><nickname>Watson</nickname></author>"
        val fb2 = Samples.fb2(file("valley.fb2"), authors = authors)
        val out = file("new.fb2")
        val others = listOf("Joseph Bell", "Mary Morstan")

        Fb2DetailsWriter.write(fb2, NewDetails(author = "Arthur Conan Doyle", others = others), out)

        assertEquals(
            listOf("Arthur Conan Doyle", "Joseph Bell", "Mary Morstan"),
            BookDetails.read(out, BookFormat.Fb2).details.authors.map { it.name },
        )
        val text = out.readText()
        // Named as they were, the first is as they were, and Bell keeps his home page.
        assertTrue(text.contains("<middle-name>Conan</middle-name>"))
        assertTrue(text.contains("<home-page>bell.example</home-page>"))
        assertFalse(text.contains("Watson"))
    }

    @Test
    fun `an FB2's details that didn't change aren't written`() {
        val fb2 = Samples.fb2(file("valley.fb2"))
        val out = file("new.fb2")

        Fb2DetailsWriter.write(fb2, NewDetails(series = NewSeries("Holmes", "5")), out)

        assertEquals(
            fb2.readText()
                .replace(
                    """<sequence name="Sherlock Holmes" number="4"/>""",
                    """<sequence name="Holmes" number="5"/>""",
                ),
            out.readText(),
        )
    }

    @Test
    fun `an FB2 in windows-1251 comes out in UTF-8, its text as it was`() {
        val text =
            lines(
                """<?xml version="1.0" encoding="windows-1251"?>""",
                """<FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0">""",
                "<description><title-info><genre>prose</genre>" +
                    "<author><first-name>Лев</first-name><last-name>Толстой</last-name></author>" +
                    "<book-title>Война и мир</book-title><lang>ru</lang></title-info></description>",
                "<body><p>«Ну, князь, Генуя и Лукка» — &#8470; 1</p></body>",
                "</FictionBook>",
                "",
            )
        val fb2 = file("war.fb2").apply { writeBytes(text.toByteArray(charset("windows-1251"))) }
        val out = file("new.fb2")

        Fb2DetailsWriter.write(fb2, NewDetails(title = "Мир"), out)

        assertEquals(
            text
                .replace("windows-1251", "UTF-8")
                .replace("<book-title>Война и мир</book-title>", "<book-title>Мир</book-title>"),
            strictDecoder(Charsets.UTF_8).decode(ByteBuffer.wrap(out.readBytes())).toString(),
        )
        assertEquals("Мир", BookDetails.read(out, BookFormat.Fb2).details.title)
    }

    @Test
    fun `a CBZ's details go into a new ComicInfo, its pages as they were stored`() {
        val cbz = Samples.cbz(file("nemo.cbz"), plain = true)
        val out = file("new.cbz")

        CbzDetailsWriter.write(
            cbz,
            NewDetails("Dreams", "W. McCay", NewSeries("Nemo", "2.5"), NewCover.Page(1)),
            out,
        )

        val found = BookDetails.read(out, BookFormat.Cbz)
        assertEquals(Details("Dreams", "W. McCay", "Nemo", 2.5, "2.5"), found.details)
        // The second page in page order, page10.png, now the cover.
        assertArrayEquals(byteArrayOf(1, 2, 3), found.cover)
        val after = entriesOf(out)
        for ((name, entry) in entriesOf(cbz)) assertEquals(name, entry, after[name])
        assertEquals(
            lines(
                """<?xml version="1.0" encoding="UTF-8"?>""",
                """<ComicInfo xmlns:xsd="http://www.w3.org/2001/XMLSchema" """ +
                    """xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">""",
                "  <Title>Dreams</Title>",
                "  <Series>Nemo</Series>",
                "  <Number>2.5</Number>",
                "  <Writer>W. McCay</Writer>",
                """  <Pages><Page Image="1" Type="FrontCover"/></Pages>""",
                "</ComicInfo>",
                "",
            ),
            String(after.getValue("ComicInfo.xml").bytes),
        )
    }

    @Test
    fun `a comic's ComicInfo keeps what didn't change`() {
        val cbz = Samples.cbz(file("nemo.cbz"), manga = true)
        val out = file("new.cbz")

        CbzDetailsWriter.write(cbz, NewDetails(title = "Slumberland"), out)

        assertEquals(
            """<?xml version="1.0"?><ComicInfo><Title>Slumberland</Title>""" +
                "<Series>Little Nemo</Series><Number>1</Number><Writer>Winsor McCay</Writer>" +
                "<Manga>YesAndRightToLeft</Manga></ComicInfo>",
            String(entriesOf(out).getValue("ComicInfo.xml").bytes),
        )
    }

    @Test
    fun `a comic's front cover moves to the page chosen`() {
        val xml =
            lines(
                "<ComicInfo>",
                "  <Series>A</Series>",
                "  <Pages>",
                """    <Page Image="0" Type="FrontCover" ImageSize="10"/>""",
                """    <Page Image="1" Type="Story"/>""",
                """    <Page Image="3"/>""",
                "  </Pages>",
                "</ComicInfo>",
            )

        assertEquals(
            lines(
                "<ComicInfo>",
                "  <Pages>",
                """    <Page Image="0" ImageSize="10"/>""",
                """    <Page Image="1" Type="Story"/>""",
                """    <Page Image="2" Type="FrontCover"/>""",
                """    <Page Image="3"/>""",
                "  </Pages>",
                "</ComicInfo>",
            ),
            comicInfoWith(xml, NewDetails(series = NewSeries("")), cover = 2),
        )
    }

    @Test
    fun `a comic's ComicInfo is read as it says it's written, and cleaned up says it's in UTF-8`() =
        runTest {
            val source = File(folder.root, "Comic.cbz")
            ZipOutputStream(source.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("01.png"))
                zip.write(Samples.PNG)
                zip.putNextEntry(ZipEntry("ComicInfo.xml"))
                val info = """<?xml version="1.0" encoding="windows-1252"?><ComicInfo>"""
                zip.write("$info<Title>Café</Title></ComicInfo>".toByteArray(LATIN))
                zip.closeEntry()
            }
            val pages = PageSource.open(source, BookFormat.Cbz, folder.newFolder())
            val info = checkNotNull((pages as ComicPageSource).comicInfo)
            pages.close()

            assertEquals(
                """<?xml version="1.0" encoding="UTF-8"?><ComicInfo><Title>Café</Title></ComicInfo>""",
                comicInfoFor(info, pages = 1),
            )
        }

    @Test
    fun `a comic's ComicInfo in Windows' letters, saying no encoding, keeps them cleaned up`() =
        runTest {
            val source = File(folder.root, "Comic.cbz")
            ZipOutputStream(source.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("01.png"))
                zip.write(Samples.PNG)
                zip.putNextEntry(ZipEntry("ComicInfo.xml"))
                zip.write("<ComicInfo><Title>Café</Title></ComicInfo>".toByteArray(LATIN))
                zip.closeEntry()
            }

            val pages = PageSource.open(source, BookFormat.Cbz, folder.newFolder())
            val info = checkNotNull((pages as ComicPageSource).comicInfo)
            pages.close()

            assertEquals("<ComicInfo><Title>Café</Title></ComicInfo>", info)
        }

    @Test
    fun `a comic's ComicInfo gives its new page count and leaves out its old list of pages`() {
        val info =
            """
            <ComicInfo>
              <Series>Little Nemo</Series>
              <PageCount>24</PageCount>
              <Manga>YesAndRightToLeft</Manga>
              <Pages>
                <Page Image="0" Type="FrontCover"/>
              </Pages>
            </ComicInfo>
            """
                .trimIndent()

        assertEquals(
            """
            <ComicInfo>
              <Series>Little Nemo</Series>
              <PageCount>22</PageCount>
              <Manga>YesAndRightToLeft</Manga>
            </ComicInfo>
            """
                .trimIndent(),
            comicInfoFor(info, pages = 22),
        )
        assertEquals("<ComicInfo></ComicInfo>", comicInfoFor("<ComicInfo><Pages /></ComicInfo>", 3))
    }

    @Test
    fun `a PDF's title and author are added to its end, keeping every byte it had`() {
        val pdf = pdf(file("old.pdf"))
        val out = file("new.pdf")

        PdfDetailsWriter.write(pdf, NewDetails("New", "Author"), out, folder.newFolder())

        val before = pdf.readBytes()
        val after = out.readBytes()
        assertTrue(after.size > before.size)
        assertArrayEquals(before, after.copyOf(before.size))
        PDDocument.load(out).use { document ->
            assertEquals("New", document.documentInformation.title)
            assertEquals("Author", document.documentInformation.author)
            val xmp =
                document.documentCatalog.metadata.exportXMPMetadata().use { String(it.readBytes()) }
            assertTrue(
                xmp.contains(
                    """<dc:title><rdf:Alt><rdf:li xml:lang="x-default">New</rdf:li></rdf:Alt></dc:title>"""
                )
            )
            assertTrue(
                xmp.contains("<dc:creator><rdf:Seq><rdf:li>Author</rdf:li></rdf:Seq></dc:creator>")
            )
            assertTrue(xmp.contains("<dc:format>application/pdf</dc:format>"))
            assertFalse(xmp.contains("Old"))
        }
    }

    @Test
    fun `a PDF's author goes when it's cleared, and its title stays if it didn't change`() {
        val pdf = pdf(file("old.pdf"))
        val out = file("new.pdf")

        PdfDetailsWriter.write(pdf, NewDetails(author = ""), out, folder.newFolder())

        PDDocument.load(out).use { document ->
            assertEquals("Old", document.documentInformation.title)
            assertNull(document.documentInformation.author)
            val xmp =
                document.documentCatalog.metadata.exportXMPMetadata().use { String(it.readBytes()) }
            assertFalse(xmp.contains("creator"))
            assertTrue(xmp.contains(">Old<"))
        }
    }

    @Test
    fun `a PDF protected from changes is saved whole, without the protection`() {
        val pdf = pdf(file("old.pdf"), protected = true)
        val out = file("new.pdf")

        PdfDetailsWriter.write(pdf, NewDetails(title = "New"), out, folder.newFolder())

        PDDocument.load(out).use { document ->
            assertFalse(document.isEncrypted)
            assertEquals("New", document.documentInformation.title)
        }
    }

    @Test
    fun `XMP without a title gets one, declaring Dublin Core's namespace if it has to`() {
        val start =
            """<x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF xmlns:rdf="${Namespaces.RDF}">"""
        val end = "</rdf:RDF></x:xmpmeta>"
        val xmp = start + """<rdf:Description rdf:about=""></rdf:Description>""" + end

        assertEquals(
            start +
                """<rdf:Description rdf:about="" xmlns:dc="${Namespaces.DC}"><dc:title>""" +
                """<rdf:Alt><rdf:li xml:lang="x-default">T</rdf:li></rdf:Alt></dc:title>""" +
                "</rdf:Description>" +
                end,
            String(xmpWith(xmp.toByteArray(), "T", null)),
        )
    }

    private fun lines(vararg lines: String) = lines.joinToString("\n")

    /** A ZIP's entry: its bytes, as unpacked, and how it's stored. */
    private data class Stored(
        val content: List<Byte>,
        val method: Int,
        val packed: Long,
        val crc: Long,
    ) {
        val bytes: ByteArray
            get() = content.toByteArray()
    }

    private fun entriesOf(zip: File): Map<String, Stored> =
        ZipFile(zip).use { file ->
            file.entries().toList().associate { entry ->
                entry.name to
                    Stored(
                        file.getInputStream(entry).use { it.readBytes() }.toList(),
                        entry.method,
                        entry.compressedSize,
                        entry.crc,
                    )
            }
        }

    /** That the ZIP's first file is its `mimetype`, stored, with nothing extra, as EPUB asks. */
    private fun assertMimetypeFirstAndStored(zip: File) {
        val bytes = zip.readBytes()
        val header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val nameLength = header.getShort(NAME_LENGTH).toInt()
        assertEquals(LOCAL_HEADER, header.getInt(0))
        assertEquals(ZipEntry.STORED, header.getShort(METHOD).toInt())
        assertEquals(0, header.getShort(EXTRA_LENGTH).toInt())
        assertEquals("mimetype", String(bytes, NAME, nameLength))
        assertEquals("application/epub+zip", String(bytes, NAME + nameLength, MIMETYPE.length))
    }

    /**
     * An EPUB 2, its package document beside its container, its old cover with the [oldCover]
     * properties, if any, as EPUB 3's are.
     */
    private fun epub2(
        file: File,
        oldCover: String? = null,
        page: String = "<html><body><p>Emma Woodhouse</p></body></html>",
        pagePath: String = "text.html",
    ): File {
        val properties = oldCover?.let { " properties=\"$it\"" }.orEmpty()
        val opf =
            """
            <?xml version="1.0" encoding="UTF-8"?>
                        <package xmlns="http://www.idpf.org/2007/opf" version="2.0" unique-identifier="id">
                          <metadata xmlns:dc="http://purl.org/dc/elements/1.1/" xmlns:opf="http://www.idpf.org/2007/opf">
                            <dc:identifier id="id">urn:kendai:emma</dc:identifier>
                            <dc:title>Emma</dc:title>
                            <dc:creator opf:file-as="Austen, Jane" opf:role="aut">Jane Austen</dc:creator>
                            <meta name="cover" content="old"/>
                          </metadata>
                          <manifest>
                            <item id="old" href="old.png" media-type="image/png"$properties/>
                            <item id="text" href="$pagePath" media-type="application/xhtml+xml"/>
                          </manifest>
                          <spine><itemref idref="text"/></spine>
                        </package>
            """
                .trimIndent()
        val container =
            """<?xml version="1.0"?><container version="1.0" """ +
                """xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles>""" +
                """<rootfile full-path="content.opf" media-type="application/oebps-package+xml"/>""" +
                "</rootfiles></container>"
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, bytes) in
                listOf(
                    "mimetype" to MIMETYPE.toByteArray(),
                    "META-INF/container.xml" to container.toByteArray(),
                    "content.opf" to opf.toByteArray(),
                    "old.png" to Samples.PNG,
                    pagePath to page.toByteArray(),
                )) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        return file
    }

    /** A one-page PDF titled Old, by Someone, saying so in its XMP too, [protected] or not. */
    private fun pdf(file: File, protected: Boolean = false): File {
        PDDocument().use { document ->
            document.addPage(PDPage())
            document.documentInformation.title = "Old"
            document.documentInformation.author = "Someone"
            val metadata = PDMetadata(document)
            metadata.importXMPMetadata(XMP.toByteArray())
            document.documentCatalog.metadata = metadata
            if (protected) {
                val permissions = AccessPermission().apply { setCanModify(false) }
                document.protect(StandardProtectionPolicy("owner", "", permissions))
            }
            document.save(file)
        }
        return file
    }

    private companion object {
        /** How Windows writes Western letters, a byte each. */
        val LATIN = charset("windows-1252")

        const val OPF = "OEBPS/content.opf"
        const val MIMETYPE = "application/epub+zip"
        const val LOCAL_HEADER = 0x04034b50
        const val METHOD = 8
        const val NAME_LENGTH = 26
        const val EXTRA_LENGTH = 28
        const val NAME = 30

        val XMP =
            """
            <?xpacket begin="${'﻿'}" id="W5M0MpCehiHzreSzNTczkc9d"?>
                        <x:xmpmeta xmlns:x="adobe:ns:meta/">
                          <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
                            <rdf:Description rdf:about="" xmlns:dc="http://purl.org/dc/elements/1.1/">
                              <dc:format>application/pdf</dc:format>
                              <dc:title><rdf:Alt><rdf:li xml:lang="x-default">Old</rdf:li></rdf:Alt></dc:title>
                              <dc:creator><rdf:Seq><rdf:li>Someone</rdf:li></rdf:Seq></dc:creator>
                            </rdf:Description>
                          </rdf:RDF>
                        </x:xmpmeta>
                        <?xpacket end="w"?>
            """
                .trimIndent()
    }
}
