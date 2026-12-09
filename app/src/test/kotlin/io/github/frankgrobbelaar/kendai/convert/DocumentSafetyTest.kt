package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.MAX_ENTRY_BYTES
import io.github.frankgrobbelaar.kendai.library.Samples
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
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

        assertFalse(web.style, web.style.contains("evil.example"))
    }

    @Test
    fun `an escape before a raw CRLF in a style sheet can't hide a fetch`() {
        val sheet = """q { background: \75""" + "\r\n" + "rl(https://evil.example/c.png); }"

        val web =
            DocumentConverter.readHtml(
                html("<html><head><style>$sheet</style></head><body><q>x</q></body></html>")
            )

        assertFalse(web.style, web.style.contains("evil.example"))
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
    fun `Markdown tables that would grow past what a book holds are refused as too big`() {
        val table = "|" + "a|".repeat(999) + "\n|" + "-|".repeat(999) + "\n" + "x\n".repeat(700)

        val why = refusal(DocumentConverter::readMarkdown, markdown("$table\n$table"))

        assertEquals(ConvertFailure.TooBig, why)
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
        assertFalse(web.style, web.style.contains("svg+xml"))
        assertTrue(web.style, web.style.contains("p { background: none; }"))
        assertTrue(
            body,
            body.contains("""<p>Drawn <img src="data:image/png;base64,AAAA" alt="Dot" /></p>"""),
        )
        assertTrue(body, body.contains("<p>Two</p>"))
    }

    @Test
    fun `a picture that grows too big before it's packed stops the conversion`() {
        val guide = folder.newFolder("guide")
        val picture = File(guide, "map.png").apply { writeBytes(Samples.PNG) }
        val web =
            DocumentConverter.readMarkdown(Samples.text(File(guide, "Guide.md"), "![Map](map.png)"))

        RandomAccessFile(picture, "rw").use { it.setLength(MAX_ENTRY_BYTES + 1L) }

        val packing = runCatching { web.resources.single().read() }
        assertTrue(packing.toString(), packing.exceptionOrNull() is IOException)
    }

    @Test
    fun `reading a document tells it's started before it reads the file`() {
        val told = mutableListOf<Float>()

        DocumentConverter.readMarkdown(markdown("# Notes\n\nWords.")) { told += it }

        assertEquals(0f, told.first())
        assertEquals(told.sorted(), told)
    }
}
