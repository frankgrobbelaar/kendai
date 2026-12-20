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
        a:hover, p::first-line { font-weight: bold; }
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
            "<ol class='roman' start='3' type='a'><li>Three</li><li>Four</li></ol>" +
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
        // A list counting in capital Roman numerals from 3, as its CSS says over its `type`.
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
        // Rules for a link's hover, for a paragraph's first line and for other media: none.
        assertFalse(text, text.contains("<b>Small"))
        assertFalse(text, text.contains("<b>Dear"))
    }

    @Test
    fun `siblings, first children and attributes pick elements, hidden ones go, small capitals shrink`() {
        val css =
            """
            p + p { text-indent: 1em; }
            p { text-indent: 0; margin: 0; }
            li:first-child { font-weight: bold; }
            [lang] { font-style: italic; }
            .sc { font-variant: small-caps; }
            .hidden { display: none; }
            span.line { display: block; }
            """
                .trimIndent()
        val body =
            "<p>First.</p><p>Second.</p><ol><li>One</li><li>Two</li></ol>" +
                "<p lang='fr'>Bonjour.</p><p><span class='sc'>It was</span> a night.</p>" +
                "<p class='hidden'>Never shown.</p>" +
                "<div><span class='line'>A line,</span><span class='line'>another.</span></div>"

        val text = textOf(mobiOf(body, css))

        val paragraphs =
            """<p height="0pt" width="0pt">First.</p><p height="0pt" width="1em">Second.</p>"""
        assertTrue(text, text.contains(paragraphs))
        assertTrue(text, text.contains("<li><b>One</b></li><li>Two</li>"))
        assertTrue(text, text.contains("<i>Bonjour.</i>"))
        assertTrue(text, text.contains("""I<font size="2">T WAS</font> a night."""))
        assertFalse(text, text.contains("Never shown"))
        assertTrue(text, text.contains("<p>A line,</p><p>another.</p>"))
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
        assertEquals(2, styles.of(other).levels())
    }

    @Test
    fun `only CSS's own selectors are followed, so a book's CSS can't run patterns over its text`() {
        val passedOver =
            listOf(
                "*:matches((a+)+$)",
                "p:matchesOwn(x)",
                "p:matchText",
                "p:has(span)",
                "p:contains(a)",
                "p:containsOwn(a)",
                "p:containsData(a)",
                "p:lt(2)",
                "p:eq(1)",
                "p:is(.a)",
                "p:not(:has(a))",
                "[class!=a]",
                "[^data]",
                "[title~=\"a b\"]",
                "[title~=(a+)+$]",
                "a:hover",
                "p::first-line",
                "p" + ".a".repeat(200),
            )
        for (selector in passedOver) {
            assertTrue(selector, MobiSheet("$selector { display: none; }").rules.isEmpty())
        }
        val followed =
            listOf(
                "*",
                "div.a > p:first-child",
                "li:nth-child(2n + 1)",
                "li:nth-last-of-type( -n+3 )",
                "p:not(.a)",
                "h1 ~ p",
                "h1+p",
                "a[href^='#']",
                "#top",
                "[lang|=en]",
                "[class~=\"note\"]",
                "p:empty",
            )
        for (selector in followed) {
            assertEquals(selector, 1, MobiSheet("$selector { display: none; }").rules.size)
        }
    }

    @Test
    fun `a word in a list is a whole word, and a language takes in its dialects`() {
        val page =
            Jsoup.parse(
                "<p class='footnote'>a</p><p class='a note'>b</p>" +
                    "<p lang='en-GB'>c</p><p lang='eng'>d</p>"
            )
        val sheet =
            MobiSheet("[class~=\"note\"] { display: none; } [lang|=en] { font-style: italic; }")
        val styles = MobiStyles(listOf(sheet))
        val (footnote, note, british, other) = page.select("p")

        assertEquals(null, styles.of(footnote).display)
        assertEquals("none", styles.of(note).display)
        assertTrue(styles.of(british).italic)
        assertFalse(styles.of(other).italic)
    }

    @Test
    fun `font-variant sets small capitals as its longhand does, and amzn-mobi's rules count`() {
        val page =
            Jsoup.parse(
                "<p class='sc'>a</p><p class='sc plain'>b</p><p class='fallback'>c</p>" +
                    "<p class='fancy'>d</p>"
            )
        val sheet =
            MobiSheet(
                """
                .sc { font-variant: small-caps; }
                p.sc { font-variant-caps: small-caps; }
                p.plain { font-variant: normal; }
                .fallback { display: none; }
                @media amzn-mobi { .fallback { display: block; } .fancy { display: none; } }
                @media amzn-kf8 { .fallback { display: none; } .fancy { display: block; } }
                """
            )
        val styles = MobiStyles(listOf(sheet))
        val (small, plain, fallback, fancy) = page.select("p")

        assertTrue(styles.of(small).smallCaps)
        assertFalse(styles.of(plain).smallCaps)
        assertEquals("block", styles.of(fallback).display)
        assertEquals("none", styles.of(fancy).display)
    }

    @Test
    fun `amzn-mobi's blocks nested deeper than any book's are left out, and read once`() {
        val page = Jsoup.parse("<p class='near'>a</p><p class='deep'>b</p>")
        val nested = 5_000
        val css =
            "@media amzn-mobi { .near { display: none; } " +
                "@media amzn-mobi { ".repeat(nested) +
                ".deep { display: none; }" +
                " }".repeat(nested) +
                " }"
        val styles = MobiStyles(listOf(MobiSheet(css)))
        val (near, deep) = page.select("p")

        assertEquals("none", styles.of(near).display)
        assertEquals(null, styles.of(deep).display)
    }

    @Test(timeout = 30_000)
    fun `comments go, one never closed to the end, and a sheet of many never closed is read at once`() {
        val page = Jsoup.parse("<p class='a'>a</p><p class='b'>b</p><p class='c'>c</p>")
        val css =
            ".a { display: none } /* .b { display: none } */ .c { display: none } " +
                "/* .a { display: block }"
        val styles = MobiStyles(listOf(MobiSheet(css)))
        val damaged = MobiSheet(".b { display: none }" + "/*a".repeat(300_000))

        assertEquals(listOf("none", null, "none"), page.select("p").map { styles.of(it).display })
        assertEquals(1, damaged.rules.size)
    }

    /** The MOBI made from a book of one chapter, [body], with [css] for its styles. */
    private fun mobiOf(body: String, css: String, contents: String? = null): File {
        val epub =
            EpubSamples.write(
                File(folder.root, "Book.epub"),
                listOf(Page("one.xhtml", body, "<style>$css</style>")),
                contents = contents,
            )
        return File(folder.root, "Book.mobi").also { EpubToMobi.write(epub, it) {} }
    }

    /** A MOBI's text, a character for each byte, so a place in it is a `filepos`. */
    private fun textOf(mobi: File): String =
        KindleFile.open(mobi).use { String(KindleText.read(it, it.first), Charsets.ISO_8859_1) }

    @Test
    fun `a link to a heading CSS starts a page with lands on that page, as its contents line does`() {
        val mobi =
            mobiOf(
                "<h1>One</h1><p><a href='#two'>To two</a></p><h2 id='two'>Two</h2><p>2.</p>",
                "h2 { page-break-before: always; }",
                contents =
                    "<li><a href='one.xhtml'>One</a></li><li><a href='one.xhtml#two'>Two</a></li>",
            )
        val text = textOf(mobi)
        val starts =
            KindleFile.open(mobi).use { kindle ->
                val first = kindle.first
                val ncx = KindleIndex.read(kindle, checkNotNull(first.ncx), first.encoding)
                // Tag 1: where each line starts.
                ncx.entries.map { checkNotNull(it.value(1)) }
            }

        val link = checkNotNull(Regex("<a filepos=0*(\\d+)>To two").find(text)).groupValues[1]
        assertTrue(text, text.startsWith("<h2", link.toInt()))
        assertTrue(text, text.startsWith("<h2", starts[1]))
        // So kendai's own reader, which starts a chapter at each break, has the heading in it.
        val book = KindleFile.open(mobi).use { MobiConverter(it, it.first, "Book").read() }
        val line = book.contents.single { it.title == "Two" }
        val chapter = book.chapters.single { it.name == line.href.substringBefore('#') }
        assertTrue(chapter.body, Jsoup.parse(chapter.body).text().startsWith("Two"))
    }

    @Test
    fun `lists and quotes are indented as far as CSS indents them, a list without markers as blocks`() {
        val css =
            """
            li { margin-left: 1em; }
            ol, ul { padding-left: 2em; }
            blockquote { margin: 1em 2em; }
            blockquote.deep { margin-left: 4.5em; }
            ul.toc { list-style: none; padding: 0; }
            ol.hand { list-style-type: none; padding-left: 0; }
            """
        val body =
            "<ol><li>One</li></ol><blockquote><p>Quoted.</p></blockquote>" +
                "<blockquote class='deep'><p>Deeper.</p></blockquote>" +
                "<ul class='toc'><li>Contents</li></ul><ol class='hand'><li>1. Counted</li></ol>"
        val text = textOf(mobiOf(body, css))

        // A MOBI indents a list or a quote by itself, about as far as CSS's own 2.5 ems, so only a
        // margin beyond that is a blockquote, and a list's item has none: its list indents it.
        val expected =
            """<ol><li>One</li></ol><blockquote height="1em"><p>Quoted.</p></blockquote>""" +
                """<blockquote><blockquote><blockquote height="1em"><p>Deeper.</p>""" +
                "</blockquote></blockquote></blockquote>" +
                // Items without markers are paragraphs, each with its margin as a blockquote.
                """<div height="1em"><blockquote><p>Contents</p></blockquote></div>""" +
                "<div><blockquote><p>1. Counted</p></blockquote></div>"
        assertTrue(text, text.contains(expected))
    }

    @Test
    fun `type sizes are measured from the size CSS starts with, as CSS measures them`() {
        fun sizeOf(css: String): Int {
            val paragraph = checkNotNull(Jsoup.parse("<p>t</p>").selectFirst("p"))
            return MobiStyles(listOf(MobiSheet(css))).of(paragraph).fontSize
        }

        assertEquals(3, sizeOf("body { font-size: 62.5% } p { font-size: 1.6em }"))
        assertEquals(3, sizeOf("html { font-size: 62.5% } p { font-size: 1.6rem }"))
        assertEquals(3, sizeOf("body { font-size: 120% } p { font-size: .85em }"))
        assertEquals(2, sizeOf("p { font-size: .85em }"))
        assertEquals(1, sizeOf("body { font-size: 62.5% }"))
    }

    @Test
    fun `a shorthand and its longhand weigh as CSS weighs them, and lines go on under what's inside`() {
        val page =
            Jsoup.parse(
                "<ol class='alpha'><li>a</li></ol><table class='plain'><tr><td>x</td></tr></table>" +
                    "<h2 class='close'>Two</h2>" +
                    "<p><span class='u'>under <span class='plain'>still</span></span></p>"
            )
        val sheet =
            MobiSheet(
                """
                ol { list-style-type: decimal; }
                ol.alpha { list-style: lower-alpha inside; }
                table { border: 1px solid; }
                table.plain { border-style: none; }
                h2 { break-before: page; }
                h2.close { page-break-before: auto; }
                span { text-decoration-line: none; }
                span.u { text-decoration: underline; }
                """
            )
        val styles = MobiStyles(listOf(sheet))
        fun styleOf(selector: String) = styles.of(checkNotNull(page.selectFirst(selector)))

        assertEquals("a", styleOf("ol").numbers)
        assertEquals("a", styleOf("li").numbers)
        assertFalse(styleOf("table").border)
        assertFalse(styleOf("h2").breakBefore)
        assertTrue(styleOf("span.u").underline)
        // CSS draws a line under what's in the element too, whatever that says.
        assertTrue(styleOf("span.plain").underline)
    }

    @Test
    fun `HTML's own align, font sizes, center, big and small count, below the book's CSS`() {
        // A chapter's heading and first letter as an EPUB made from a MOBI has them.
        val body =
            "<p align='center' style='margin-top: 5em; text-indent: 0pt'>" +
                "<font size='5'> IV.</font><br /><font size='5'> THE BOSCOMBE VALLEY MYSTERY</font></p>" +
                "<p><font size='5'>W</font>e were seated.</p><center>Centred.</center>" +
                "<p class='left' align='center'>Left.</p>" +
                "<p>A <big>big</big>, <small>small</small> and " +
                "<font size='+1'>bigger</font> word.</p>"
        val mobi = mobiOf(body, "p.left { text-align: left; }")
        val text = textOf(mobi)

        val heading =
            """<p align="center" height="5em" width="0pt"><font size="5">IV.</font><br/>""" +
                """<font size="5">THE BOSCOMBE VALLEY MYSTERY</font></p>"""
        assertTrue(text, text.contains(heading))
        assertTrue(text, text.contains("""<p><font size="5">W</font>e were seated.</p>"""))
        assertTrue(text, text.contains("""<p align="center">Centred.</p>"""))
        // The book's CSS outweighs HTML's own align.
        assertTrue(text, text.contains("""<p align="left">Left.</p>"""))
        val words =
            """<p>A <font size="4">big</font>, <font size="2">small</font> and """ +
                """<font size="4">bigger</font> word.</p>"""
        assertTrue(text, text.contains(words))
        // And kendai's own MOBI reader shows them again.
        val book = KindleFile.open(mobi).use { MobiConverter(it, it.first, "Book").read() }
        val page = Jsoup.parse(book.chapters.joinToString("") { it.body })
        val shown = checkNotNull(page.selectFirst("p:contains(BOSCOMBE)"))
        assertEquals("center", shown.attr("align"))
        assertEquals(
            listOf("IV.", "THE BOSCOMBE VALLEY MYSTERY"),
            shown.select("font[size=5]").map { it.text() },
        )
        val first = checkNotNull(page.selectFirst("p:contains(seated)"))
        assertEquals("W", checkNotNull(first.selectFirst("font[size=5]")).text())
    }
}
