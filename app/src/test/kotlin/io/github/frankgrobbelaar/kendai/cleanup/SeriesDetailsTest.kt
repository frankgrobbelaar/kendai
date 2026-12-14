package io.github.frankgrobbelaar.kendai.cleanup

import io.github.frankgrobbelaar.kendai.books.comicInfoOf
import io.github.frankgrobbelaar.kendai.library.BookDetails
import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.Samples
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A series and its number: read just as the book writes them, and written only once changed. */
@RunWith(RobolectricTestRunner::class)
class SeriesDetailsTest {
    @get:Rule val folder = TemporaryFolder()

    private fun file(name: String) = File(folder.root, name)

    @Test
    fun `a comic's series renamed keeps its number, such as 1A, and a blank number goes`() {
        val xml = "<ComicInfo><Series>Nemo</Series><Number>1A</Number></ComicInfo>"
        fun written(series: NewSeries) =
            comicInfoOf(comicInfoWith(xml, NewDetails(series = series), cover = null))

        assertEquals(
            mapOf("Series" to "Little Nemo", "Number" to "1A"),
            written(NewSeries("Little Nemo")),
        )
        assertEquals(
            mapOf("Series" to "Nemo", "Number" to "Annual"),
            written(NewSeries(number = "Annual")),
        )
        assertEquals(mapOf("Series" to "Nemo"), written(NewSeries(number = "")))
        assertEquals(emptyMap<String, String>(), written(NewSeries("")))
    }

    @Test
    fun `an FB2's series renamed keeps its number, and a blank number goes`() {
        val fb2 = Samples.fb2(file("valley.fb2"))
        val renamed = file("renamed.fb2")
        val unnumbered = file("unnumbered.fb2")

        Fb2DetailsWriter.write(fb2, NewDetails(series = NewSeries("Holmes")), renamed)
        Fb2DetailsWriter.write(fb2, NewDetails(series = NewSeries(number = "")), unnumbered)

        val holmes = BookDetails.read(renamed, BookFormat.Fb2).details
        assertEquals("Holmes" to "4", holmes.series to holmes.seriesNumber)
        val sherlock = BookDetails.read(unnumbered, BookFormat.Fb2).details
        assertEquals("Sherlock Holmes" to "", sherlock.series to sherlock.seriesNumber)
        assertNull(sherlock.seriesIndex)
    }

    @Test
    fun `a number that's no number is read as the book writes it, with nothing to sort by`() {
        val fb2 = Samples.fb2(file("valley.fb2"))
        fb2.writeText(fb2.readText().replace("number=\"4\"", "number=\" NaN \""))

        val details = BookDetails.read(fb2, BookFormat.Fb2).details

        assertEquals("NaN", details.seriesNumber)
        assertNull(details.seriesIndex)
    }

    @Test
    fun `an EPUB's series is its collection of the type series, written where it's read`() {
        val epub =
            epub3(
                file("whale.epub"),
                """<meta property="belongs-to-collection" id="set">Box set</meta>""",
                """<meta property="collection-type" refines="#set">set</meta>""",
                """<meta property="belongs-to-collection" id="s">Sea stories</meta>""",
                """<meta property="collection-type" refines="#s">series</meta>""",
                """<meta property="group-position" refines="#s">2</meta>""",
            )
        val out = file("new.epub")
        val before = BookDetails.read(epub, BookFormat.Epub).details

        EpubDetailsWriter.write(epub, NewDetails(series = NewSeries("Whaling", "3")), out)

        assertEquals("Sea stories" to "2", before.series to before.seriesNumber)
        val after = BookDetails.read(out, BookFormat.Epub).details
        assertEquals("Whaling" to "3", after.series to after.seriesNumber)
        assertTrue(opfOf(out).contains(""">Box set</meta>"""))
    }

    @Test
    fun `an EPUB's collection with no type is its series before Calibre's`() {
        val epub =
            epub3(
                file("whale.epub"),
                """<meta property="belongs-to-collection" id="s">Sea stories</meta>""",
                """<meta name="calibre:series" content="Old stories"/>""",
                """<meta name="calibre:series_index" content="9"/>""",
            )
        val out = file("new.epub")

        EpubDetailsWriter.write(epub, NewDetails(series = NewSeries(number = "3")), out)

        assertEquals("Sea stories", BookDetails.read(epub, BookFormat.Epub).details.series)
        val after = BookDetails.read(out, BookFormat.Epub).details
        assertEquals("Sea stories" to "3", after.series to after.seriesNumber)
    }

    private fun opfOf(epub: File): String =
        ZipFile(epub).use { zip ->
            zip.getInputStream(zip.getEntry("content.opf")).use { String(it.readBytes()) }
        }

    /** An EPUB 3 called The Whale, its package document's metadata holding [metas] too. */
    private fun epub3(file: File, vararg metas: String): File {
        val opf =
            """<?xml version="1.0" encoding="UTF-8"?>""" +
                """<package xmlns="http://www.idpf.org/2007/opf" version="3.0" """ +
                """unique-identifier="id"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/">""" +
                """<dc:identifier id="id">urn:kendai:whale</dc:identifier>""" +
                "<dc:title>The Whale</dc:title>" +
                metas.joinToString("") +
                """</metadata><manifest><item id="text" href="text.html" """ +
                """media-type="application/xhtml+xml"/></manifest>""" +
                """<spine><itemref idref="text"/></spine></package>"""
        val container =
            """<?xml version="1.0"?><container version="1.0" """ +
                """xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles>""" +
                """<rootfile full-path="content.opf" media-type="application/oebps-package+xml"/>""" +
                "</rootfiles></container>"
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, text) in
                listOf(
                    "mimetype" to "application/epub+zip",
                    "META-INF/container.xml" to container,
                    "content.opf" to opf,
                    "text.html" to "<html><body><p>Call me Ishmael.</p></body></html>",
                )) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(text.toByteArray())
                zip.closeEntry()
            }
        }
        return file
    }
}
