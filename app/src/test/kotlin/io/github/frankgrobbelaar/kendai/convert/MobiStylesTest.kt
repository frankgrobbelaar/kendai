package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.convert.EpubSamples.Page
import io.github.frankgrobbelaar.kendai.library.KindleFile
import java.io.File
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A book's CSS in a MOBI, as far as MOBI 6 can show it: in the tags and attributes Mobipocket's
 * readers know, and read back through kendai's own MOBI reader.
 */
@RunWith(RobolectricTestRunner::class)
class MobiStylesTest {
    @get:Rule val folder = TemporaryFolder()

    private val css =
        """
        @charset "utf-8";
        /* The book's look. */
        body { text-align: justify; }
        p { text-indent: 1.5em; margin: 0; }
        p.first, .letter p { text-indent: 0; }
        h2 { page-break-before: always; font-size: 1.5em; margin-top: 2em; }
        .letter { margin-left: 2em; margin-top: 1em; font-style: italic; }
        span.b { font-weight: bold; }
        span.u { text-decoration: underline; }
        .gone { text-decoration: line-through; }
        strong.plain { font-weight: normal; }
        #small { font-size: 0.8em; }
        ol.roman { list-style-type: upper-roman; }
        td.num { text-align: right; }
        table { border: 1px solid black; }
        a:hover, p + p { font-weight: bold; }
        @media amzn-kf8 { p { font-weight: bold; } }
        """
            .trimIndent()

    private val body =
        "<h1>One</h1>" +
            "<p class='first'>First <span class='b'>bold</span>, <span class='u'>under</span>, " +
            "<span class='gone'>gone</span>, <strong class='plain'>plain</strong>.</p>" +
            "<p id='small'>Small print.</p>" +
            "<div class='letter'><p>Dear reader,</p><p style='text-align: right'>Yours.</p></div>" +
            "<h2>Two</h2><p class='center'>Centred.</p>" +
            "<ol class='roman' start='3'><li>Three</li><li>Four</li></ol>" +
            "<table><caption>Sums</caption><tr><th colspan='2'>Head</th></tr>" +
            "<tr><td>a</td><td class='num'>1</td></tr></table>"

    private fun mobi(): File {
        val head =
            "<link rel='stylesheet' type='text/css' href='styles/book.css'/>" +
                "<style>.center { text-align: center; }</style>"
        val epub =
            EpubSamples.write(
                File(folder.root, "Styled.epub"),
                listOf(Page("one.xhtml", body, head)),
                files = mapOf("OEBPS/styles/book.css" to css.toByteArray()),
            )
        return File(folder.root, "Styled.mobi").also { EpubToMobi.write(epub, it) {} }
    }

    @Test
    fun `what the CSS says is written as the tags and attributes Mobipocket's readers know`() {
        val text = KindleFile.open(mobi()).use { String(KindleText.read(it, it.first)) }

        // Bold, underline and strike from classes, and a strong that CSS says isn't bold.
        assertTrue(text, text.contains("""<h1 align="justify">One</h1>"""))
        val first =
            """<p align="justify" height="0pt" width="0pt">First <b>bold</b>, <u>under</u>, """ +
                """<s>gone</s>, plain.</p>"""
        assertTrue(text, text.contains(first))
        // An id's smaller type, and the indent all paragraphs have, in points.
        val small =
            """<p align="justify" height="0pt" width="18pt"><font size="2">Small print.</font></p>"""
        assertTrue(text, text.contains(small))
        // A left margin of two ems as two blockquotes, the space above the letter, and italic.
        val letter =
            """<blockquote><blockquote><div align="justify" height="1em">""" +
                """<p align="justify" height="0pt" width="0pt"><i>Dear reader,</i></p>""" +
                """<p align="right" height="0pt" width="0pt"><i>Yours.</i></p>""" +
                "</div></blockquote></blockquote>"
        assertTrue(text, text.contains(letter))
        // A page break before the heading, bigger type in it, and a class from the page's own.
        val two =
            """<mbp:pagebreak/><h2 align="justify" height="2em"><font size="5">Two</font></h2>"""
        assertTrue(text, text.contains(two))
        assertTrue(
            text,
            text.contains("""<p align="center" height="0pt" width="18pt">Centred.</p>"""),
        )
        // A list counting in capital Roman numerals from 3.
        val list =
            """<ol align="justify" height="0pt" start="3" type="I"><li align="justify">Three</li>""" +
                """<li align="justify">Four</li></ol>"""
        assertTrue(text, text.contains(list))
        // A table as a table, with a border, its caption before it.
        val table =
            """<p align="justify">Sums</p><table border="1"><tr>""" +
                """<th colspan="2" align="justify">Head</th></tr><tr><td align="justify">a</td>""" +
                """<td align="right">1</td></tr></table>"""
        assertTrue(text, text.contains(table))
        // Rules for a link's hover, for the paragraph after another and for other media: none.
        assertFalse(text, text.contains("<b>Small"))
        assertFalse(text, text.contains("<b>Dear"))
    }

    @Test
    fun `kendai's own MOBI reader shows the styles again`() {
        val book = KindleFile.open(mobi()).use { MobiConverter(it, it.first, "Styled").read() }
        val page = Jsoup.parse(book.chapters.joinToString("") { it.body })

        val first = checkNotNull(page.selectFirst("p:contains(First)"))
        assertEquals("justify", first.attr("align"))
        assertEquals("margin-top: 0pt; text-indent: 0pt", first.attr("style"))
        assertEquals("bold", checkNotNull(page.selectFirst("b")).text())
        assertEquals("under", checkNotNull(page.selectFirst("u")).text())
        assertEquals("gone", checkNotNull(page.selectFirst("s")).text())
        assertEquals("Small print.", checkNotNull(page.selectFirst("font[size=2]")).text())
        assertEquals("Two", checkNotNull(page.selectFirst("h2 font[size=5]")).text())
        val dear = checkNotNull(page.selectFirst("i:contains(Dear reader)"))
        assertEquals(2, dear.parents().count { it.normalName() == "blockquote" })
        val list = checkNotNull(page.selectFirst("ol"))
        assertEquals("3", list.attr("start"))
        assertEquals("I", list.attr("type"))
        assertEquals(listOf("Three", "Four"), list.select("li").map { it.text() })
        val table = checkNotNull(page.selectFirst("table[border=1]"))
        assertEquals("2", checkNotNull(table.selectFirst("th")).attr("colspan"))
        assertEquals(listOf("Head", "a", "1"), table.select("th, td").map { it.text() })
        assertEquals("right", checkNotNull(table.select("td").last()).attr("align"))
    }

    @Test
    fun `the declaration CSS would pick wins, important first, then the own, the weightier, the later`() {
        val page = Jsoup.parse("<p id='x' class='a' style='font-size: 2em'>t</p><p class='a'>u</p>")
        val sheet =
            MobiSheet(
                """
                #x { text-align: right; }
                p.a { text-align: center; text-indent: 1em; }
                p { text-align: left !important; font-style: italic; }
                .a { text-indent: 2em; }
                p.a { text-indent: 3em; margin: 1em 0 2em 4% }
                """
            )
        val styles = MobiStyles(listOf(sheet))
        val (x, other) = page.select("p")

        assertEquals("left", styles.of(x).align)
        assertEquals(3f, styles.of(x).indent)
        assertEquals(2f, styles.of(x).scale)
        assertEquals(1f, styles.of(other).scale)
        assertTrue(styles.of(other).italic)
        // A margin's shorthand gives each side, a percentage a share of a line of 40 ems.
        assertEquals(1f, styles.of(other).above)
        assertEquals(2f, styles.of(other).below)
        assertEquals(2, styles.of(other).levels)
    }
}
