package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.MAX_ENTRY_BYTES
import io.github.frankgrobbelaar.kendai.library.Samples
import io.github.frankgrobbelaar.kendai.within
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * However a document is written, it converts in time and memory a phone has, says how far it's got
 * as it goes, so Cancel stops it soon, and keeps to what a book can hold.
 */
@RunWith(RobolectricTestRunner::class)
class DocumentLimitsTest {
    @get:Rule val folder = TemporaryFolder()

    private fun html(text: String): File = Samples.text(File(folder.root, "Page.html"), text)

    /** The book [markdown] in a folder with the drawing [svg], as map.svg, makes. */
    private fun withDrawing(svg: String, markdown: String = "![Map](map.svg)"): WebBook {
        val guide = folder.newFolder()
        File(guide, "map.svg").writeText(svg)
        return DocumentConverter.readMarkdown(Samples.text(File(guide, "Guide.md"), markdown))
    }

    @Test
    fun `a drawing's paint that points at its own parts again and again converts at once`() {
        val paint = "url(#".repeat(20_000)
        val page =
            """<html><body><p id="x">a</p><svg viewBox="0 0 1 1"><g id="x"></g>""" +
                """<rect width="1" height="1" fill="$paint"/></svg></body></html>"""

        val web = within(seconds = 5) { DocumentConverter.readHtml(html(page)) }

        assertTrue(web.chapters.single().body.contains("""<g id="x-1"></g>"""))
    }

    @Test
    fun `thousands of elements with the same id convert at once, each with an id of its own`() {
        val page = "<html><body>" + "<b id=n>x</b>".repeat(30_000) + "</body></html>"

        val web = within(seconds = 5) { DocumentConverter.readHtml(html(page)) }

        val body = web.chapters.single().body
        assertTrue(body.startsWith("""<b id="n">x</b><b id="n-1">x</b><b id="n-2">x</b>"""))
        assertTrue(body.endsWith("""<b id="n-29999">x</b>"""))
    }

    @Test
    fun `a big page says how far it's got every thousand elements of each step, so Cancel holds`() {
        val page = "<html><body>" + "<p id=n>x</p>".repeat(20_000) + "</body></html>"
        val told = mutableListOf<Float>()

        DocumentConverter.readHtml(html(page)) { told += it }

        // Twenty reports each as the page is parsed, as its body is copied and as its ids are made.
        assertTrue(told.size.toString(), told.size >= 60)
        assertEquals(told.sorted(), told)
    }

    @Test
    fun `a page's direction and language are kept only as words a browser reads as them`() {
        val long = "x".repeat(100_000)
        val odd =
            DocumentConverter.readHtml(
                html(
                    """<html lang="$long" dir="up"><body lang="$long" dir="sideways">""" +
                        """<p dir="down" lang="en_GB">x</p></body></html>"""
                )
            )
        val good =
            DocumentConverter.readHtml(
                html(
                    """<html lang="zh-Hant-TW" dir="RTL"><body lang="en-GB">""" +
                        """<p dir="LTR" lang="de-CH-1996">x</p></body></html>"""
                )
            )

        assertEquals("und", odd.details.language)
        assertEquals("", odd.chapters.single().bodyAttributes)
        assertEquals("<p>x</p>", odd.chapters.single().body)
        assertEquals("zh-Hant-TW", good.details.language)
        assertEquals("""dir="rtl" lang="en-GB"""", good.chapters.single().bodyAttributes)
        assertEquals("""<p dir="ltr" lang="de-CH-1996">x</p>""", good.chapters.single().body)
    }

    @Test
    fun `wrappers stop being copied into chapters past a budget, and each keeps its words`() {
        val sections = (1..500).joinToString("") { "<h1>$it</h1><p>Words $it.</p>" }
        val page =
            """<html><body dir="rtl" lang="he"><div class="${"c".repeat(100_000)}">""" +
                "$sections</div></body></html>"

        val web = DocumentConverter.readHtml(html(page))

        assertEquals(500, web.chapters.size)
        assertTrue(web.chapters.sumOf { it.body.length } < 2_000_000)
        for ((i, chapter) in web.chapters.withIndex()) {
            assertTrue(chapter.body, chapter.body.contains("<p>Words ${i + 1}.</p>"))
            assertEquals("""dir="rtl" lang="he"""", chapter.bodyAttributes)
        }
    }

    @Test
    fun `a drawing with more elements than a drawing can have leaves its words`() {
        val svg = "<svg>" + "<rect/>".repeat(MAX_DRAWING_ELEMENTS) + "</svg>"

        val web = withDrawing(svg)

        assertTrue(web.resources.isEmpty())
        assertTrue(web.chapters.single().body, web.chapters.single().body.contains("Map"))
    }

    @Test
    fun `a drawing that would be written bigger than a file of a book can be leaves its words`() {
        // Each & is written as &amp;, five times as long.
        val svg = "<svg><text>" + "&".repeat(MAX_ENTRY_BYTES / 4) + "</text></svg>"

        val web = withDrawing(svg)

        assertTrue(web.resources.isEmpty())
        assertTrue(web.chapters.single().body, web.chapters.single().body.contains("Map"))
    }
}
