package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.Samples
import io.github.frankgrobbelaar.kendai.library.bookXmlParser
import java.io.File
import java.io.StringReader
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.xmlpull.v1.XmlPullParser

/** A document's markup read as its writer meant it, and written as a reader can show it. */
@RunWith(RobolectricTestRunner::class)
class DocumentMarkupTest {
    @get:Rule val folder = TemporaryFolder()

    private fun html(text: String, name: String = "Page.html"): File =
        Samples.text(File(folder.newFolder(), name), text)

    private fun markdown(text: String): File =
        Samples.text(File(folder.newFolder(), "Notes.md"), text)

    /** The book [markdown] in a folder with the drawing [svg], as map.svg, makes. */
    private fun withDrawing(svg: String, markdown: String = "![Map](map.svg)"): WebBook {
        val guide = folder.newFolder()
        File(guide, "map.svg").writeText(svg)
        return DocumentConverter.readMarkdown(Samples.text(File(guide, "Guide.md"), markdown))
    }

    /** Whether [text] is XML a reader's parser reads to its end. */
    private fun isXml(text: String): Boolean {
        val parser = bookXmlParser().apply { setInput(StringReader(text)) }
        return runCatching {
            generateSequence { parser.next() }.first { it == XmlPullParser.END_DOCUMENT }
        }
            .isSuccess
    }

    @Test
    fun `a page that says it's right to left makes a book whose pages turn right to left`() {
        val arabic =
            DocumentConverter.readHtml(
                html(
                    """<html dir="rtl" lang="ar"><body><h1>أ</h1><p>x</p><h1>ب</h1><p>y</p>""" +
                        "</body></html>"
                )
            )
        val body =
            DocumentConverter.readHtml(html("""<html><body dir="RTL"><p>x</p></body></html>"""))
        val turned =
            DocumentConverter.readHtml(
                html("""<html dir="rtl"><body dir="ltr"><p>x</p></body></html>""")
            )

        val opf = entryOf(arabic, "OEBPS/content.opf")
        assertTrue(opf, opf.contains("""page-progression-direction="rtl""""))
        assertTrue(body.details.rightToLeft)
        assertFalse(turned.details.rightToLeft)
    }

    @Test
    fun `a document that starts with a rule keeps what follows unless it all reads as front matter`() {
        val ruled =
            DocumentConverter.readMarkdown(
                markdown(
                    """
                    ---
                    Note: this guide is a draft.

                    # Getting started

                    Install it.

                    ---

                    # Next steps

                    Run it.
                    """
                        .trimIndent()
                )
            )

        assertEquals("Getting started", ruled.details.title)
        val book = ruled.chapters.joinToString("") { it.body }
        assertTrue(book, book.contains("<p>Note: this guide is a draft.</p>"))
        assertTrue(book, book.contains("""<h1 id="getting-started">Getting started</h1>"""))
    }

    @Test
    fun `front matter can have lists, comments, blocks and tables, as YAML and TOML write them`() {
        val yaml =
            DocumentConverter.readMarkdown(
                markdown(
                    """
                    ---
                    title: Rich
                    # Sorted later.
                    tags:
                    - games
                      # Indented.
                    - guides
                    summary: |
                      Two lines
                      of words.

                    ---
                    Words.
                    """
                        .trimIndent()
                )
            )
        val toml =
            DocumentConverter.readMarkdown(
                markdown(
                    """
                    +++
                    title = "Plain"
                    # Hugo's.
                    [params]
                      draft = true

                    +++
                    Words.
                    """
                        .trimIndent()
                )
            )

        for ((book, title) in listOf(yaml to "Rich", toml to "Plain")) {
            assertEquals(title, book.details.title)
            assertEquals("<p>Words.</p>", book.chapters.single().body.trim())
        }
    }

    @Test
    fun `a drawing's style sheet is its text and CDATA, not what's in its comments`() {
        val sheets =
            """<style><!-- p { display: none; } --></style>""" +
                """<style>.land { fill: green; }<!-- old --></style>""" +
                """<style><![CDATA[.sea { fill: blue; }]]></style>"""
        val page =
            DocumentConverter.readHtml(
                html(
                    """<html><body><svg viewBox="0 0 1 1">$sheets<rect width="1" height="1"/>""" +
                        "</svg><p>x</p></body></html>"
                )
            )
        val file =
            withDrawing(
                """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1 1">$sheets""" +
                    """<rect width="1" height="1"/></svg>"""
            )

        val svg = file.resources.single().read().decodeToString()
        for (styles in listOf(page.styles, svg)) {
            assertFalse(styles, styles.contains("display: none"))
            assertTrue(styles, styles.contains(".land { fill: green; }"))
            assertTrue(styles, styles.contains(".sea { fill: blue; }"))
        }
    }

    @Test
    fun `an SVG file whose drawing is only in a comment leaves its words`() {
        val web = withDrawing("<!-- <svg> -->Just words", markdown = "![Fake](map.svg)")

        assertTrue(web.resources.isEmpty())
        assertTrue(web.chapters.single().body, web.chapters.single().body.contains("Fake"))
    }

    @Test
    fun `a drawing is packed as XML a reader's parser reads, as a page is`() {
        val web =
            withDrawing(
                """<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 10 10">""" +
                    "<text>a${Char(1)}b</text></svg>"
            )

        val svg = web.resources.single().read().decodeToString()
        assertTrue(svg, isXml(svg))
        assertTrue(svg, svg.contains("<text>ab</text>"))
    }

    @Test
    fun `an XHTML page's CDATA is words, and a style sheet's stays a style sheet`() {
        val web =
            DocumentConverter.readHtml(
                html(
                    """<html xmlns="http://www.w3.org/1999/xhtml"><head><title>T</title>""" +
                        "<style>/*<![CDATA[*/ p > b { color: red; } /*]]>*/</style></head>" +
                        "<body><p><![CDATA[x < y & z]]></p></body></html>",
                    "Page.xhtml",
                )
            )

        assertEquals("<p>x &lt; y &amp; z</p>", web.chapters.single().body)
        assertTrue(web.styles, web.styles.contains("p > b { color: red; }"))
    }

    @Test
    fun `an XHTML attribute's value can hold what closes an empty element`() {
        val web =
            DocumentConverter.readHtml(
                html(
                    """<html><body><p title="a/>b">x</p><p title='c/>d'/><p>y</p></body></html>""",
                    "Page.xhtml",
                )
            )

        val paragraphs = Jsoup.parseBodyFragment(web.chapters.single().body).select("p")
        assertEquals(listOf("a/>b", "c/>d", ""), paragraphs.map { it.attr("title") })
        assertEquals(listOf("x", "", "y"), paragraphs.map { it.text() })
    }

    @Test
    fun `a link in a drawing's text is kept as a span of its text, and elsewhere as a group`() {
        val web =
            DocumentConverter.readHtml(
                html(
                    """<html><body><svg viewBox="0 0 10 10"><text x="1" y="5">Go """ +
                        """<a href="#x">here</a></text><a href="#y"><rect width="1" height="1"/>""" +
                        "</a></svg></body></html>"
                )
            )

        val body = web.chapters.single().body
        assertTrue(body, body.contains("""<text x="1" y="5">Go <tspan>here</tspan></text>"""))
        assertTrue(body, body.contains("""<g><rect width="1" height="1""""))
    }
}
