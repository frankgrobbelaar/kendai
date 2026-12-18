package io.github.frankgrobbelaar.kendai.cleanup

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDMetadata
import io.github.frankgrobbelaar.kendai.books.comicInfoOf
import io.github.frankgrobbelaar.kendai.library.Samples
import io.github.frankgrobbelaar.kendai.library.strictDecoder
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * Details written into what's been written over before, or what another tool left odd or broken,
 * which a long job doesn't fail over at its end.
 */
@RunWith(RobolectricTestRunner::class)
class DetailsEdgeCasesTest {
    @get:Rule val folder = TemporaryFolder()

    private fun file(name: String) = File(folder.root, name)

    /** How Windows writes Western letters, a byte each. */
    private val latin = charset("windows-1252")

    private val start =
        """<x:xmpmeta xmlns:x="adobe:ns:meta/"><rdf:RDF xmlns:rdf="${Namespaces.RDF}">"""
    private val end = "</rdf:RDF></x:xmpmeta>"

    @Test
    fun `XMP written twice keeps one title and one author, and an author cleared goes`() {
        val xmp = start + """<rdf:Description rdf:about=""></rdf:Description>""" + end

        val once = xmpWith(xmp.toByteArray(), "T", "A")
        val twice = String(xmpWith(once, "U", "B"))
        val cleared = String(xmpWith(twice.toByteArray(), null, ""))

        assertEquals(1, Regex("<dc:title>").findAll(twice).count())
        assertEquals(1, Regex("<dc:creator>").findAll(twice).count())
        assertTrue(twice.contains(">U</rdf:li>") && twice.contains(">B</rdf:li>"))
        assertFalse(cleared.contains("creator"))
        assertTrue(cleared.contains(">U</rdf:li>"))
    }

    @Test
    fun `an author whose element says what dc stands for itself is the one cleared`() {
        val xmp =
            start +
                """<rdf:Description rdf:about=""><dc:creator xmlns:dc="${Namespaces.DC}">""" +
                "<rdf:Seq><rdf:li>A</rdf:li></rdf:Seq></dc:creator></rdf:Description>" +
                end

        val written = String(xmpWith(xmp.toByteArray(), null, ""))

        assertFalse(written.contains("creator"))
    }

    @Test
    fun `a description a pantry keeps of another document stays as it is`() {
        val other =
            "<rdf:Description><dc:title><rdf:Alt>" +
                """<rdf:li xml:lang="x-default">Other</rdf:li>""" +
                "</rdf:Alt></dc:title></rdf:Description>"
        val xmp =
            start +
                """<rdf:Description rdf:about="" xmlns:dc="${Namespaces.DC}" """ +
                """xmlns:xmpMM="http://ns.adobe.com/xap/1.0/mm/">""" +
                "<xmpMM:Pantry><rdf:Bag><rdf:li>$other</rdf:li></rdf:Bag></xmpMM:Pantry>" +
                "</rdf:Description>" +
                end

        val written = String(xmpWith(xmp.toByteArray(), "T", null))

        assertTrue(written.contains(other))
        assertTrue(written.contains("""<rdf:li xml:lang="x-default">T</rdf:li>"""))
    }

    @Test
    fun `XMP that isn't UTF-8 is left as it is, and the document information still written`() {
        val xmp =
            (start +
                    """<rdf:Description rdf:about="" xmlns:dc="${Namespaces.DC}"><dc:title>""" +
                    """<rdf:Alt><rdf:li xml:lang="x-default">Café</rdf:li></rdf:Alt>""" +
                    "</dc:title></rdf:Description>" +
                    end)
                .toByteArray(Charsets.ISO_8859_1)
        val pdf = file("old.pdf")
        PDDocument().use { document ->
            document.addPage(PDPage())
            document.documentCatalog.metadata =
                PDMetadata(document).apply { importXMPMetadata(xmp) }
            document.save(pdf)
        }
        val out = file("new.pdf")

        PdfDetailsWriter.write(pdf, NewDetails(title = "New"), out, folder.newFolder())

        PDDocument.load(out).use { document ->
            assertEquals("New", document.documentInformation.title)
            val kept = document.documentCatalog.metadata.exportXMPMetadata().use { it.readBytes() }
            assertArrayEquals(xmp, kept)
        }
    }

    @Test
    fun `a ComicInfo that's blank or isn't one is started afresh`() {
        for (xml in listOf("", "  \n", "<Comic><Title>Old</Title></Comic>", "Not XML at all")) {
            val written = comicInfoWith(xml, NewDetails(title = "Dreams"), cover = null)

            assertEquals(xml, mapOf("Title" to "Dreams"), comicInfoOf(written))
        }
    }

    @Test
    fun `a CBZ whose ComicInfo isn't in the encoding it says keeps all it says, read as Windows'`() {
        // As a tool writes it in Windows' Latin letters, saying it's UTF-8.
        val info =
            """<?xml version="1.0" encoding="UTF-8"?>""" +
                """<ComicInfo xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">""" +
                "<Title>Café</Title><Summary>Un rêve.</Summary><Manga>YesAndRightToLeft</Manga>" +
                """<Pages><Page Image="0" Type="FrontCover" ImageWidth="800"/></Pages></ComicInfo>"""
        val cbz = file("nemo.cbz")
        ZipOutputStream(cbz.outputStream()).use { zip ->
            val files = listOf("1.png" to Samples.PNG, "ComicInfo.xml" to info.toByteArray(latin))
            for ((name, bytes) in files) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        val out = file("new.cbz")

        CbzDetailsWriter.write(cbz, NewDetails(title = "Rêves"), out)

        val written =
            ZipFile(out).use { it.getInputStream(it.getEntry("ComicInfo.xml")).readBytes() }
        assertEquals(info.replace("Café", "Rêves"), written.toString(Charsets.UTF_8))
    }

    @Test
    fun `a CBZ whose names aren't UTF-8 gets its details, its names as they're stored`() {
        // As a comic zipped on a Japanese Windows: its names in Shift_JIS, which it doesn't say.
        assertWrittenAsStored(listOf("アキラ/001.png", "アキラ/002.png"), charset("Shift_JIS"))
    }

    @Test
    fun `names with a backslash's byte keep it too, though they're in no folder`() {
        // In a name from Windows with no slash, a byte read as a backslash is taken for a DOS
        // path's slash, as 表's second is in Shift_JIS, 95 5C. Japanese Windows' code page reads
        // it as it's stored, but can't read 俓, 82 5C in GBK, at all, and reads 許功, B3 5C A5 5C
        // in Big5, with backslashes: so for each, the next is tried.
        assertWrittenAsStored(listOf("表紙.png", "ページ01.png"), charset("Shift_JIS"))
        assertWrittenAsStored(listOf("俓.png", "002.png"), charset("GBK"))
        assertWrittenAsStored(listOf("許功.png", "002.png"), charset("Big5"))
    }

    @Test
    fun `a ZIP whose names say they're UTF-8 but for one that isn't is refused, saying so`() {
        // As when a tool that says its names are UTF-8 adds a page to an older tool's ZIP.
        val cbz = cbz(listOf("001.png", "café.png"), Charsets.ISO_8859_1)
        flag(cbz, "001.png", UTF8_NAMES)

        val refused =
            assertThrows(IOException::class.java) {
                CbzDetailsWriter.write(cbz, NewDetails(title = "Dreams"), file("new.cbz"))
            }

        // Read in UTF-8, as the others are, é is no character, so it's a question mark.
        assertEquals(
            "caf?.png isn't UTF-8, though others in the ZIP say theirs are",
            refused.message,
        )
    }

    @Test
    fun `a ZIP with a file encrypted is refused, saying so, as a copy wouldn't say it is`() {
        val cbz = cbz(listOf("001.png", "002.png"), Charsets.UTF_8)
        flag(cbz, "002.png", ENCRYPTED)

        val refused =
            assertThrows(IOException::class.java) {
                CbzDetailsWriter.write(cbz, NewDetails(title = "Dreams"), file("new.cbz"))
            }

        assertEquals("002.png is encrypted", refused.message)
    }

    @Test
    fun `an FB2 with white space before its declaration comes out in UTF-8 too`() {
        val text =
            "\n  " +
                """<?xml version="1.0" encoding="windows-1251"?>""" +
                """<FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0">""" +
                "<description><title-info><book-title>Война и мир</book-title></title-info>" +
                "</description><body><p>Ну, князь</p></body></FictionBook>"
        val fb2 = file("war.fb2").apply { writeBytes(text.toByteArray(charset("windows-1251"))) }
        val out = file("new.fb2")

        Fb2DetailsWriter.write(fb2, NewDetails(title = "Мир"), out)

        assertEquals(
            text.replace("windows-1251", "UTF-8").replace("Война и мир", "Мир"),
            strictDecoder(Charsets.UTF_8).decode(ByteBuffer.wrap(out.readBytes())).toString(),
        )
    }

    /**
     * Writes details into a CBZ of [pages] named in [encoding], which it doesn't say, and checks
     * its names come out as they were stored, a new ComicInfo.xml after them, with its details.
     */
    private fun assertWrittenAsStored(pages: List<String>, encoding: Charset) {
        val cbz = cbz(pages, encoding)
        val out = file("${encoding.name()} new.cbz")

        CbzDetailsWriter.write(cbz, NewDetails(title = "Akira"), out)

        // Read a byte a character, as the names are stored, which fails for any said to be UTF-8.
        val written =
            ZipFile(out, Charsets.ISO_8859_1).use { zip ->
                zip.entries().toList().associate { it.name to zip.getInputStream(it).readBytes() }
            }
        val stored = pages.map { String(it.toByteArray(encoding), Charsets.ISO_8859_1) }
        assertEquals(stored + "ComicInfo.xml", written.keys.toList())
        assertArrayEquals(Samples.PNG, written.getValue(stored.first()))
        assertEquals(mapOf("Title" to "Akira"), comicInfoOf(written.getValue("ComicInfo.xml")))
    }

    /**
     * A CBZ of [pages], each a PNG, named in [encoding], which it doesn't say but for UTF-8, from
     * Windows, as Java writes ZIPs.
     */
    private fun cbz(pages: List<String>, encoding: Charset): File =
        file("${encoding.name()}.cbz").also { cbz ->
            ZipOutputStream(cbz.outputStream(), encoding).use { zip ->
                for (name in pages) {
                    zip.putNextEntry(ZipEntry(name))
                    zip.write(Samples.PNG)
                    zip.closeEntry()
                }
            }
        }

    /**
     * Sets [bits] among the flags of [zip]'s file called [name], a byte a character, in its local
     * header and in the central directory, as another tool might have written them.
     */
    private fun flag(zip: File, name: String, bits: Int) {
        val bytes = zip.readBytes()
        val header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        // A byte a character, where the name is in the text is where it is in the file: just after
        // a header, whose flags are a set way before it.
        val text = String(bytes, Charsets.ISO_8859_1)
        for (at in Regex.fromLiteral(name).findAll(text).map { it.range.first }) {
            val flags =
                when {
                    header.getInt(at - LOCAL_NAME) == LOCAL_HEADER -> at - LOCAL_NAME + LOCAL_FLAGS
                    header.getInt(at - CENTRAL_NAME) == CENTRAL_HEADER ->
                        at - CENTRAL_NAME + CENTRAL_FLAGS
                    else -> continue
                }
            header.putShort(flags, (header.getShort(flags).toInt() or bits).toShort())
        }
        zip.writeBytes(bytes)
    }

    private companion object {
        const val LOCAL_HEADER = 0x04034b50
        const val LOCAL_FLAGS = 6
        const val LOCAL_NAME = 30
        const val CENTRAL_HEADER = 0x02014b50
        const val CENTRAL_FLAGS = 8
        const val CENTRAL_NAME = 46

        /** The flag that says a file is encrypted, and the one that says its name is UTF-8. */
        const val ENCRYPTED = 0x0001
        const val UTF8_NAMES = 0x0800
    }
}
