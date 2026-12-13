package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.BookFormat
import io.github.frankgrobbelaar.kendai.library.MAX_ENTRY_BYTES
import io.github.frankgrobbelaar.kendai.library.Samples
import java.io.File
import java.io.FileNotFoundException
import java.io.RandomAccessFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/**
 * A document can't fetch anything, hang the conversion or fill the memory, however it's written.
 */
@RunWith(RobolectricTestRunner::class)
class DocumentSafetyTest {
    @get:Rule val folder = TemporaryFolder()

    private fun html(text: String, name: String = "Page.html"): File =
        Samples.text(File(folder.root, name), text)

    private fun markdown(text: String): File = Samples.text(File(folder.root, "Notes.md"), text)

    /** The body of the one chapter the HTML page [text] makes. */
    private fun bodyOf(text: String): String =
        DocumentConverter.readHtml(html("<html><body>$text</body></html>")).chapters.single().body

    /** Why reading [file] was refused, or null if it wasn't. */
    private fun refusal(read: (File) -> WebBook, file: File): ConvertFailure? =
        (runCatching { read(file) }.exceptionOrNull() as? ConvertException)?.why

    /** All the book the HTML page [text] makes holds as text: its styles and its chapters. */
    private fun everythingIn(text: String): String {
        val web = DocumentConverter.readHtml(html(text))
        return web.styles + web.chapters.joinToString("") { it.body }
    }

    /** All the book a page with the style sheet [sheet] makes holds as text. */
    private fun withSheet(sheet: String): String =
        everythingIn("<html><head><style>$sheet</style></head><body><p>x</p></body></html>")

    /** The book a page with each of the style sheets [sheets] makes. */
    private fun withSheets(vararg sheets: String): WebBook =
        DocumentConverter.readHtml(
            html(
                "<html><head>${sheets.joinToString("") { "<style>$it</style>" }}</head>" +
                    "<body><p>x</p></body></html>"
            )
        )

    /** The drawing packed from [svg], as map.svg beside a document that shows it. */
    private fun drawingFrom(svg: String): String {
        val guide = folder.newFolder()
        File(guide, "map.svg").writeText(svg)
        val web =
            DocumentConverter.readMarkdown(Samples.text(File(guide, "Guide.md"), "![](map.svg)"))
        return entryOf(web, "OEBPS/images/picture-1.svg")
    }

    @Test
    fun `sheets are files of their own, so pieces that pass alone can't join into a fetch`() {
        val pieces =
            listOf(
                """\75""" to "rl(https://evil.example/joined.png)",
                """\69""" to """mage-set("https://evil.example/joined.png" 1x)""",
                """\73""" to """rc("https://evil.example/joined.png")""",
            )
        for ((start, rest) in pieces) {
            val web = withSheets("p { background-image: $start", "$rest }")

            // Both pieces are kept, as neither fetches on its own, each in a file of its own.
            assertEquals(listOf("p { background-image: $start", "$rest }"), web.sheets)
        }
    }

    @Test
    fun `a sheet's unclosed comment, block or string, or url( in a name, ends with it`() {
        val first =
            listOf(
                "p { color: blue",
                "/* a note",
                """p { content: "open""",
                "#url( p { color: blue }",
                "@url( p { color: blue }",
                """\31 url( p { color: blue }""",
            )
        for (sheet in first) {
            val web = withSheets(sheet, "h1 { color: red }")

            assertEquals(web.sheets.toString(), "h1 { color: red }", web.sheets.last())
            assertEquals(stylesWith(web.sheets.size), web.chapters.single().head)
        }
    }

    @Test
    fun `a sheet that fetches through an escape goes, and only it`() {
        for (url in listOf("""u\rl(""", """\75rl(""")) {
            val web =
                withSheets(
                    "p { background: ${url}https://evil.example/escaped.png) }",
                    "h1 { color: red }",
                )

            assertEquals(listOf("h1 { color: red }"), web.sheets)
        }
    }

    @Test
    fun `a control character XML refuses can't join a drawing's sheet into a fetch`() {
        val drawing =
            drawingFrom(
                "<svg><style>rect { fill: u${Char(1)}rl(https://evil.example/control.png) }</style>" +
                    """<rect width="1" height="1"/></svg>"""
            )

        assertFalse(drawing, fetchesAsCss(drawing))
        assertTrue(drawing, drawing.contains("<rect"))
    }

    @Test
    fun `a drawing's sheets are kept apart, so pieces that pass alone can't join into a fetch`() {
        val drawing =
            drawingFrom(
                """<svg><style>rect { fill: \75</style>""" +
                    "<style>rl(https://evil.example/joined.png) }</style>" +
                    """<rect width="1" height="1"/></svg>"""
            )

        assertFalse(drawing, fetchesAsCss(drawing))
        assertTrue(drawing, drawing.contains("<rect"))
        assertEquals(drawing, 2, drawing.split("<style").size - 1)
    }

    @Test
    fun `a url( in a string or a comment can't hide a fetch after it`() {
        val sheets =
            listOf(
                """p { content: 'url("#'; background: url(https://evil.example/s.png); content: '"' }""",
                """p { /* url("# */ background: url(https://evil.example/c.png); /* " */ }""",
            )
        val styles =
            listOf(
                """content: 'url(&quot;#'; background: url(https://evil.example/s.png); """ +
                    """content: '&quot;'""",
                """/* url(&quot;# */ background: url(https://evil.example/c.png); /* &quot; */""",
            )

        for (sheet in sheets) {
            val book = withSheet(sheet)
            assertFalse(book, book.contains("evil.example"))
        }
        for (style in styles) assertEquals("<p>x</p>", bodyOf("""<p style="$style">x</p>"""))
    }

    @Test
    fun `a line break or a vertical tab can't end a url('s quotes early to hide a fetch`() {
        val after = "); background: url(https://evil.example/lf.png); content: "
        val sheets =
            listOf(
                """p { background: url("#a""" + "\n" + after + """"x" }""",
                """p { background: url('#a""" + "\n" + after + """'x' }""",
                """p { background: url(""" + Char(VERTICAL_TAB) + """"#a""" + after + """"x" }""",
            )

        for (sheet in sheets) {
            val book = withSheet(sheet)
            assertFalse(book, book.contains("evil.example"))
        }
        val drawn =
            everythingIn(
                """<html><body><svg><style>${sheets.first()}</style>""" +
                    """<rect width="1" height="1"/></svg></body></html>"""
            )
        assertFalse(drawn, drawn.contains("evil.example"))
    }

    @Test
    fun `an escape before a CRLF in a style attribute can't hide a fetch`() {
        val body =
            bodyOf("""<p style="background: \75&#13;&#10;rl(https://evil.example/a.png)">x</p>""")

        assertEquals("<p>x</p>", body)
    }

    @Test
    fun `an escape before a CRLF in a drawing's style sheet can't hide a fetch`() {
        val web =
            DocumentConverter.readHtml(
                html(
                    """<html><body><svg><style>p{background:\75&#13;&#10;rl(https://evil.example/b.png)}</style>
<rect width="1" height="1"/></svg></body></html>"""
                )
            )

        assertFalse(web.styles, web.styles.contains("evil.example"))
    }

    @Test
    fun `an escape before a raw CRLF in a style sheet can't hide a fetch`() {
        val sheet = """q { background: \75""" + "\r\n" + "rl(https://evil.example/c.png); }"

        val web =
            DocumentConverter.readHtml(
                html("<html><head><style>$sheet</style></head><body><q>x</q></body></html>")
            )

        assertFalse(web.styles, web.styles.contains("evil.example"))
    }

    @Test
    fun `an escape before a CRLF in a drawing's paint can't hide a fetch`() {
        val body =
            bodyOf(
                """<svg viewBox="0 0 2 2"><circle r="1" fill="\75&#13;&#10;rl(https://evil.example/d.png)"/></svg>"""
            )

        assertFalse(body, body.contains("evil.example"))
        assertFalse(body, body.contains("fill"))
        assertTrue(body, body.contains("""<circle r="1""""))
    }

    @Test
    fun `an escape before a CRLF can't hide a list of pictures to fetch`() {
        val body =
            bodyOf(
                """<p style="background-image: \69&#13;&#10;mage-set('https://evil.example/e.png' 1x)">x</p>"""
            )

        assertEquals("<p>x</p>", body)
    }

    @Test
    fun `an escape before a CRLF can't hide a picture fetched by src`() {
        val body =
            bodyOf(
                """<p style="background-image: \73&#13;&#10;rc('https://evil.example/f.png')">x</p>"""
            )

        assertEquals("<p>x</p>", body)
    }

    @Test
    fun `a control character XHTML leaves out can't join an escape's digits into a fetch`() {
        val body = bodyOf("""<p style="background: \7&#1;5rl(https://evil.example/g.png)">x</p>""")

        assertEquals("<p>x</p>", body)
    }

    @Test(timeout = 30_000)
    fun `a megabyte of spaces in an XHTML tag converts at once`() {
        val wide = "<html><body><p" + " ".repeat(1_000_000) + ">x</p></body></html>"

        val web = DocumentConverter.readHtml(html(wide, "Wide.xhtml"))

        assertEquals("<p>x</p>", web.chapters.single().body)
    }

    @Test
    fun `a document bigger than kendai reads whole is refused as too big`() {
        val file = File(folder.root, "Huge.html")
        RandomAccessFile(file, "rw").use { it.setLength(MAX_DOCUMENT_BYTES + 1L) }

        assertEquals(ConvertFailure.TooBig, refusal(DocumentConverter::readHtml, file))
    }

    @Test
    fun `Markdown tables that would grow past what a book holds are refused before they're read`() {
        val table = "|" + "a|".repeat(999) + "\n|" + "-|".repeat(999) + "\n" + "x\n".repeat(700)
        val told = mutableListOf<Float>()

        val why = refusal({ DocumentConverter.readMarkdown(it) { told += it } }, markdown(table))

        assertEquals(ConvertFailure.TooBig, why)
        // Refused as soon as the file is read and decoded, by the count of what commonmark could
        // make of it. Parsed, the table's 700,000 cells would make too many elements too, but only
        // once commonmark held them all, telling how far the page had got as it went.
        assertEquals(listOf(0f, 0.1f, 0.1f), told)
    }

    @Test
    fun `a page that would make more elements than a book holds is refused as too big`() {
        // A browser opens again, in every paragraph, each of the dozen styles the first left open.
        val open = (1..12).joinToString("") { """<b class="c$it">""" }
        val page = "<html><body><p>$open" + "<p>x".repeat(30_000) + "</body></html>"

        assertEquals(ConvertFailure.TooBig, refusal(DocumentConverter::readHtml, html(page)))
    }

    @Test
    fun `Markdown whose links would make too long a page is refused as too big`() {
        val text = "[a]: https://example.com/" + "x".repeat(100_000) + "\n\n" + "[a] ".repeat(400)

        assertEquals(
            ConvertFailure.TooBig,
            refusal(DocumentConverter::readMarkdown, markdown(text)),
        )
    }

    @Test
    fun `a heading inside a heading isn't one, and a heading's words are cut short`() {
        val nested = "<h1>x<div>".repeat(100)
        val words = "word ".repeat(60_000)

        val web = DocumentConverter.readHtml(html("<html><body>$nested$words</body></html>"))

        val line = web.contents.single()
        assertTrue(line.title, line.title.length <= 201)
        assertTrue(line.title, line.title.endsWith("…"))
        assertEquals(line.title, web.chapters.single().title)
        assertEquals(line.title, web.details.title)
        val body = web.chapters.single().body
        val ids = Regex("""id="([^"]*)"""").findAll(body).map { it.groupValues[1] }.toList()
        assertEquals(1, ids.size)
        assertTrue(ids.single(), ids.single().length <= 200)
    }

    @Test
    fun `an unclosed heading that holds the document gives a short title`() {
        val paragraphs = (1..2000).joinToString("") { "<p>Paragraph $it of the document.</p>" }

        val web = DocumentConverter.readHtml(html("<html><body><h1>Title$paragraphs</body></html>"))

        val title = web.chapters.single().title
        assertTrue(title, title.length <= 201)
        assertTrue(title, title.startsWith("Title Paragraph 1 of the document. Paragraph 2"))
        assertTrue(title, title.endsWith("…"))
        assertEquals(title, web.details.title)
        assertEquals(title, web.contents.single().title)
    }

    @Test
    fun `an SVG data picture comes in nowhere, as a drawing in it could fetch something`() {
        val svg = "data:image/svg+xml;base64,PHN2Zy8+"

        val web =
            DocumentConverter.readHtml(
                html(
                    """<html><head><style>p { background: url("$svg"); }</style></head><body>
<p><img src="$svg" alt="Drawn"> <img src="data:image/png;base64,AAAA" alt="Dot"></p>
<p style="background: url($svg)">Two</p><svg viewBox="0 0 1 1"><image href="$svg"/></svg></body></html>"""
                )
            )

        val body = web.chapters.single().body
        assertFalse(body, body.contains("svg+xml"))
        assertFalse(web.styles, web.styles.contains("svg+xml"))
        assertTrue(web.styles, web.styles.contains("p { background: none; }"))
        assertTrue(
            body,
            body.contains("""<p>Drawn <img src="data:image/png;base64,AAAA" alt="Dot" /></p>"""),
        )
        assertTrue(body, body.contains("<p>Two</p>"))
    }

    @Test
    fun `a picture that grows too big before it's packed stops the conversion`() = runBlocking {
        val guide = folder.newFolder("guide")
        val picture = File(guide, "map.png").apply { writeBytes(Samples.PNG) }
        val source = Samples.text(File(guide, "Guide.md"), "![Map](map.png)")
        val to = File(folder.root, "Guide.epub")
        var grown = false

        val failure = runCatching {
            BookConverter().convert(source, BookFormat.Epub, to) { done ->
                // Once the book is being packed, chapters first, its picture not yet.
                if (done >= PACKING && !grown) {
                    RandomAccessFile(picture, "rw").use {
                        it.setLength(MAX_ENTRY_BYTES + 1L)
                    }
                    grown = true
                }
            }
        }
            .exceptionOrNull()

        assertTrue(grown)
        assertEquals(ConvertFailure.Damaged, (failure as? ConvertException)?.why)
        assertFalse(to.exists())
    }

    @Test
    fun `reading a document tells it's started before it reads the file`() {
        val file = markdown("# Notes\n\nWords.")
        var told = 0

        // Taken away as it's told the reading has started, the file is gone when it's read.
        val reading = runCatching {
            DocumentConverter.readMarkdown(file) { if (++told == 1) file.delete() }
        }

        assertTrue(reading.toString(), reading.exceptionOrNull() is FileNotFoundException)
    }
}

/** The character CSS reads as any other, and Kotlin and Java read as a space. */
private const val VERTICAL_TAB = 0x0B

/** Whether [css], with its escapes read as CSS reads them, fetches something from the web. */
private fun fetchesAsCss(css: String): Boolean {
    val read =
        CSS_ESCAPE.replace(css) { escape ->
                val (hex, other) = escape.destructured
                if (hex.isEmpty()) other else String(Character.toChars(hex.toInt(HEX)))
            }
            .lowercase()
    return listOf("url(https", "image-set(", "src(").any { it in read }
}

/** How deep in blocks [css] is at [index], as CSS reads it, and whether that's in a comment. */
private fun whereIn(css: String, index: Int): Pair<Int, Boolean> {
    check(index >= 0) { "Not in the sheet" }
    var depth = 0
    var at = 0
    while (at < index) {
        if (css.startsWith("/*", at)) {
            val end = css.indexOf("*/", at + 2)
            if (end < 0 || end >= index) return depth to true
            at = end + 2
        } else {
            if (css[at] == '{') depth++
            if (css[at] == '}') depth--
            at++
        }
    }
    return depth to false
}

/** An escape in CSS: up to six hex digits and a space after them, or any other character. */
private val CSS_ESCAPE = Regex("""\\(?:([0-9a-fA-F]{1,6})[ \t\n\r\f]?|([^\n\r\f0-9a-fA-F]))""")
private const val HEX = 16

/** How far a conversion has got when it starts packing the book it's written up. */
private const val PACKING = 0.9f
