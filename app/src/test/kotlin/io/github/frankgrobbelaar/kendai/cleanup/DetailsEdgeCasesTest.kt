package io.github.frankgrobbelaar.kendai.cleanup

import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDMetadata
import io.github.frankgrobbelaar.kendai.books.comicInfoOf
import io.github.frankgrobbelaar.kendai.library.BookDetails
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.Samples
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
    fun `a CBZ whose ComicInfo can't be read gets a new one`() {
        val broken =
            """<?xml version="1.0" encoding="UTF-8"?><ComicInfo><Title>Café</Title></ComicInfo>"""
                .toByteArray(Charsets.ISO_8859_1)
        val cbz = file("nemo.cbz")
        ZipOutputStream(cbz.outputStream()).use { zip ->
            for ((name, bytes) in listOf("1.png" to Samples.PNG, "ComicInfo.xml" to broken)) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(bytes)
                zip.closeEntry()
            }
        }
        val out = file("new.cbz")

        CbzDetailsWriter.write(cbz, NewDetails(title = "Dreams"), out)

        assertEquals("Dreams", BookDetails.read(out, BookFormat.Cbz).details.title)
    }

    @Test
    fun `a CBZ whose names aren't UTF-8 gets its details, its names as they're stored`() {
        // As a comic zipped on a Japanese Windows: its names in Shift_JIS, which it doesn't say.
        val shiftJis = charset("Shift_JIS")
        val pages = listOf("アキラ/001.png", "アキラ/002.png")
        val cbz = file("akira.cbz")
        ZipOutputStream(cbz.outputStream(), shiftJis).use { zip ->
            for (name in pages) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(Samples.PNG)
                zip.closeEntry()
            }
        }
        val out = file("new.cbz")

        CbzDetailsWriter.write(cbz, NewDetails(title = "Akira"), out)

        // Read a byte a character, as the names are stored, which fails for any said to be UTF-8.
        val written =
            ZipFile(out, Charsets.ISO_8859_1).use { zip ->
                zip.entries().toList().associate { it.name to zip.getInputStream(it).readBytes() }
            }
        val stored = pages.map { String(it.toByteArray(shiftJis), Charsets.ISO_8859_1) }
        assertEquals(stored + "ComicInfo.xml", written.keys.toList())
        assertArrayEquals(Samples.PNG, written.getValue(stored.first()))
        assertEquals(mapOf("Title" to "Akira"), comicInfoOf(written.getValue("ComicInfo.xml")))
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
}
