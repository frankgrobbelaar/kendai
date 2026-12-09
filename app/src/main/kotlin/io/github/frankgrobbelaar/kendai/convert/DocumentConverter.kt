package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.MAX_ENTRY_BYTES
import io.github.frankgrobbelaar.kendai.library.PlainText
import io.github.frankgrobbelaar.kendai.library.readUpTo
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import org.commonmark.ext.autolink.AutolinkExtension
import org.commonmark.ext.footnotes.FootnotesExtension
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.ext.task.list.items.TaskListItemsExtension
import org.commonmark.parser.Parser as MarkdownParser
import org.commonmark.renderer.html.HtmlRenderer
import org.jsoup.nodes.Document
import org.jsoup.parser.Parser
import org.jsoup.parser.StreamParser

/**
 * Reads a Markdown or HTML document as an HTML page, for [DocumentWriter] to write up as a book.
 * Markdown becomes HTML through commonmark as GitHub writes it, with its tables, struck words, bare
 * links, task lists and footnotes, and without the front matter it may start with
 * ([PlainText.markdownOf]). HTML is parsed by jsoup as the HTML standard says, as a browser with
 * scripts turned off would, and XHTML too, once the elements it writes empty the XML way are
 * written as HTML's.
 *
 * A document is read whole, so how much of it there can be is bounded, before each step that would
 * take more memory than its bound allows: its bytes ([MAX_DOCUMENT_BYTES]), Markdown's nodes
 * ([MAX_MARKDOWN_NODES]) and the page Markdown makes ([MAX_PAGE_CHARS]), and the elements of the
 * page ([MAX_ELEMENTS]). A document past one is too big to convert.
 */
internal object DocumentConverter {
    /**
     * Reads the Markdown document in [file], in the encoding it's in, telling [report] how far it
     * got, from 0 to 1: before it reads the file, once it has, and once it's parsed.
     */
    fun readMarkdown(file: File, report: (Float) -> Unit = {}): WebBook {
        report(0f)
        val bytes = bytesOf(file)
        report(READ)
        val markdown = PlainText.markdownOf(PlainText.textOf(bytes))
        val page = pageOf(htmlOf(markdown.body))
        report(PARSED)
        return DocumentWriter(file, identifierOf(bytes), page, markdown.title, null) {
                report(PARSED + (1 - PARSED) * it)
            }
            .write()
    }

    /**
     * Reads the HTML page in [file], in the encoding it says it's in, or else the one its bytes
     * suggest, telling [report] how far it got, from 0 to 1: before it reads the file, once it has,
     * and once it's parsed.
     */
    fun readHtml(file: File, report: (Float) -> Unit = {}): WebBook {
        report(0f)
        val bytes = bytesOf(file)
        report(READ)
        val text = PlainText.htmlTextOf(bytes)
        // XHTML is XML: an empty element written the XML way, such as <a id="top"/>, would hold
        // the rest of the page if it were read as HTML.
        val xhtml = file.extension.equals("xhtml", ignoreCase = true)
        val page = pageOf(if (xhtml) Xhtml.asHtml(text) else text)
        report(PARSED)
        return DocumentWriter(file, identifierOf(bytes), page, page.title(), languageOf(page)) {
                report(PARSED + (1 - PARSED) * it)
            }
            .write()
    }

    /** [file]'s bytes, or TooBig if there are more than [MAX_DOCUMENT_BYTES], even as it's read. */
    private fun bytesOf(file: File): ByteArray {
        val length = file.length()
        if (length > MAX_DOCUMENT_BYTES) throw ConvertException(ConvertFailure.TooBig)
        val bytes = file.inputStream().use { it.readUpTo(MAX_DOCUMENT_BYTES + 1, length) }
        if (bytes.size > MAX_DOCUMENT_BYTES) throw ConvertException(ConvertFailure.TooBig)
        return bytes
    }

    /**
     * [markdown] as an HTML page, or TooBig if commonmark could make more than [MAX_MARKDOWN_NODES]
     * nodes of it, which it holds all at once, or if the page would be longer than
     * [MAX_PAGE_CHARS], as one whose links say again and again where they lead can be.
     */
    private fun htmlOf(markdown: String): String {
        if (nodesAtMost(markdown) > MAX_MARKDOWN_NODES) {
            throw ConvertException(ConvertFailure.TooBig)
        }
        val html = BoundedText(MAX_PAGE_CHARS)
        try {
            RENDERER.render(MARKDOWN.parse(markdown), html)
        } catch (e: BoundedText.Full) {
            throw ConvertException(ConvertFailure.TooBig, e)
        }
        return html.toString()
    }

    /**
     * At most how many nodes commonmark makes of [markdown]. Each node but the document and a
     * table's cells starts at a mark: a line's start, or ASCII punctuation, as `-`, `*`, `[` and
     * `|` are, each of which starts two at most, as a line starts a paragraph and its words, or a
     * `-` a list item and its paragraph. A table's rows each have as many cells as its head,
     * however few they're written with: at most as many as a line of it with a `-` divides, until a
     * blank line.
     */
    private fun nodesAtMost(markdown: String): Long {
        var marks = 0L
        var cells = 0L
        var width = 0L
        for (line in markdown.lineSequence()) {
            marks +=
                1 + line.count { it.code < ASCII && !it.isLetterOrDigit() && !it.isWhitespace() }
            if (line.all { it == ' ' || it == '\t' }) {
                width = 0
            } else {
                if ('-' in line) width = maxOf(width, line.count { it == '|' } + 1L)
                cells += width
            }
        }
        return 2 * marks + cells + 2
    }

    /**
     * [html] parsed as a browser parses it, or TooBig if it makes more than [MAX_ELEMENTS]
     * elements, counted as they're parsed, so the parser stops once there are.
     */
    private fun pageOf(html: String): Document =
        StreamParser(Parser.htmlParser()).use { parser ->
            var count = 0
            parser.parse(html, "").iterator().forEach {
                if (++count > MAX_ELEMENTS) throw ConvertException(ConvertFailure.TooBig)
            }
            parser.document()
        }

    /** A page's language, as its root says it in HTML or in XML, or else its body, as Word's. */
    private fun languageOf(page: Document): String? {
        val root = page.selectFirst("html")
        return listOfNotNull(root?.attr("lang"), root?.attr("xml:lang"), page.body().attr("lang"))
            .firstOrNull { it.isNotBlank() }
    }

    /** An id for a document made from its bytes, so the same document keeps one. */
    private fun identifierOf(bytes: ByteArray): String =
        "urn:uuid:${UUID.nameUUIDFromBytes(MessageDigest.getInstance("SHA-1").digest(bytes))}"

    private val EXTENSIONS =
        listOf(
            TablesExtension.create(),
            StrikethroughExtension.create(),
            AutolinkExtension.create(),
            TaskListItemsExtension.create(),
            FootnotesExtension.create(),
        )
    private val MARKDOWN = MarkdownParser.builder().extensions(EXTENSIONS).build()
    private val RENDERER = HtmlRenderer.builder().extensions(EXTENSIONS).build()

    /** How far reading a document has got once it's read, and once it's parsed. */
    private const val READ = 0.1f
    private const val PARSED = 0.4f

    private const val ASCII = 0x80
}

/** Text written up to [most] characters, past which it's [Full]. */
private class BoundedText(private val most: Int) : Appendable {
    private val text = StringBuilder()

    override fun append(csq: CharSequence?): Appendable = append(csq, 0, csq?.length ?: NULL)

    override fun append(csq: CharSequence?, start: Int, end: Int): Appendable {
        if (text.length + end - start > most) throw Full()
        text.append(csq, start, end)
        return this
    }

    override fun append(c: Char): Appendable {
        if (text.length + 1 > most) throw Full()
        text.append(c)
        return this
    }

    override fun toString(): String = text.toString()

    /**
     * What writing past the bound throws: not an IOException, which commonmark would wrap in
     * another, hiding why.
     */
    class Full : RuntimeException("More text than a book holds")

    private companion object {
        /** How long `null` is, as an Appendable writes it. */
        const val NULL = 4
    }
}

/**
 * The most bytes a document can have: as many as kendai reads of any one file of a book
 * ([MAX_ENTRY_BYTES]). Like an FB2 book, which is bounded by nothing but the memory Android gives
 * kendai, 256 MB on most phones, a document is read whole; unlike one, it's in memory as bytes, as
 * text and as a page at once, and then as chapters. A 16 MB page of prose took 55 MB at most to
 * read and write up on the JVM, and one written as Word writes them, with 177,000 elements, 123 MB:
 * half of what there is, as twice as much wouldn't fit.
 */
internal const val MAX_DOCUMENT_BYTES = MAX_ENTRY_BYTES

/**
 * The most elements a document's page can make, more than a 16 MB page written as Word writes one
 * makes. Each takes 200 to 700 bytes, as it's parsed, copied and written into chapters, so a page
 * this big can take 175 MB. A page can make far more elements than it has tags, as a browser opens
 * again in each paragraph each of a dozen styles left open, so they're counted as it's parsed.
 */
internal const val MAX_ELEMENTS = 250_000

/**
 * The most nodes commonmark could make of a Markdown document, as counted before it parses it
 * (`nodesAtMost`). Commonmark holds them all at once, at up to 90 bytes each on the JVM, 45 MB in
 * all. The count is four to seven times what a real document makes, so up to 4 MB of prose can be
 * read, and 1.5 MB of notes thick with links, lists and code.
 */
internal const val MAX_MARKDOWN_NODES = 500_000

/**
 * The longest page Markdown can make: twice as long as the longest document, room enough for the
 * tags commonmark writes, but not for links whose places are given once and written out again and
 * again.
 */
internal const val MAX_PAGE_CHARS = 2 * MAX_DOCUMENT_BYTES
