package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.files.Source
import io.github.frankgrobbelaar.kendai.files.bytesAt
import io.github.frankgrobbelaar.kendai.library.MAX_ENTRY_BYTES
import io.github.frankgrobbelaar.kendai.library.PlainText
import io.github.frankgrobbelaar.kendai.library.readUpTo
import java.io.File
import java.io.Reader
import java.nio.charset.Charset
import java.security.MessageDigest
import java.util.UUID
import org.commonmark.ext.autolink.AutolinkExtension
import org.commonmark.ext.footnotes.FootnotesExtension
import org.commonmark.ext.gfm.strikethrough.StrikethroughExtension
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.ext.task.list.items.TaskListItemMarker
import org.commonmark.ext.task.list.items.TaskListItemsExtension
import org.commonmark.internal.InlineParserImpl
import org.commonmark.node.AbstractVisitor
import org.commonmark.node.CustomNode
import org.commonmark.node.Paragraph
import org.commonmark.parser.InlineParser
import org.commonmark.parser.Parser as MarkdownParser
import org.commonmark.parser.PostProcessor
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
 * page ([MAX_ELEMENTS]). A document past one is too big to convert. Each step says how far it's got
 * as it goes, every thousand elements or so, so Cancel stops it soon.
 */
internal object DocumentConverter {
    /**
     * Reads the Markdown document in [file], in the encoding it's in, telling [report] how far it
     * got, from 0 to 1: before it reads the file, once it has, as it's parsed, and as it's written
     * up. A guide read as a book is read so too, its words from [source], the guide itself or its
     * copy in UTF-8, in the [charset] the guide reader reads it in.
     */
    fun readMarkdown(
        file: File,
        source: File = file,
        charset: Charset? = null,
        report: (Float) -> Unit = {},
    ): WebBook {
        report(0f)
        val bytes = bytesOf(source)
        report(READ)
        val text = PlainText.textOf(bytes, charset)
        report(READ)
        val markdown = PlainText.markdownOf(text)
        val html = htmlOf(markdown.body) { report(READ + (MARKED - READ) * it) }
        val page = pageOf(html) { report(MARKED + (PARSED - MARKED) * it) }
        report(PARSED)
        return DocumentWriter(file, identifierOf(bytes), page, markdown.title, null) {
                report(PARSED + (1 - PARSED) * it)
            }
            .write()
    }

    /**
     * Reads the HTML page in [file], in the encoding it says it's in, or else the one its bytes
     * suggest, telling [report] how far it got, from 0 to 1: before it reads the file, once it has,
     * as it's parsed, and as it's written up.
     */
    fun readHtml(file: File, report: (Float) -> Unit = {}): WebBook {
        report(0f)
        val bytes = bytesOf(file)
        report(READ)
        val page =
            pageOf(htmlIn(file.name, bytes) { report(READ) }) {
                report(READ + (PARSED - READ) * it)
            }
        report(PARSED)
        return DocumentWriter(file, identifierOf(bytes), page, page.title(), languageOf(page)) {
                report(PARSED + (1 - PARSED) * it)
            }
            .write()
    }

    /**
     * The title of the Markdown document [source] reads, on the device or on a server, as its book
     * has it ([titleOf]): read the same way, from as much of it as the library reads ([startOf]),
     * up to its last whole line if it goes on. Front matter still open there is read to its end,
     * from the whole file, as the book reads it, so a `---` that never closes is a rule to both.
     * Only the start of what follows is made into a page, where a title is: [TITLE_NODES] of
     * Markdown's nodes, [TITLE_PAGE_CHARS] of HTML and [TITLE_ELEMENTS] elements at most, so the
     * many items or links of a few hundred kilobytes can't take the memory a book's page can.
     * Throws a ConvertException if the file is too big to read whole when it has to be.
     */
    fun markdownTitleOf(source: Source): String? {
        val start = startOf(source)
        val begun = PlainText.textOf(start.bytes)
        val text =
            when {
                start.whole -> begun
                PlainText.opensFrontMatter(wholeLinesOf(begun)) -> PlainText.textOf(bytesOf(source))
                else -> wholeLinesOf(begun)
            }
        val markdown = PlainText.markdownOf(text)
        val html = htmlStartOf(linesUpTo(markdown.body, TITLE_NODES), TITLE_PAGE_CHARS)
        return titleOf(markdown.title, pageStartOf(html, TITLE_ELEMENTS))
    }

    /**
     * The title of the HTML page [source] reads, called [name], as its book has it ([titleOf]):
     * read the same way, from as much of it as the library reads ([startOf]), as far as its first
     * [TITLE_ELEMENTS] elements, where a title is.
     */
    fun htmlTitleOf(source: Source, name: String): String? {
        val page = pageStartOf(htmlIn(name, startOf(source).bytes), TITLE_ELEMENTS)
        return titleOf(page.title(), page)
    }

    /**
     * As much of [source] as the library reads for its title: all of it, if it's no more than
     * [TITLE_BYTES], so it's read in the encoding its book is; or else as many whole characters of
     * UTF-8 as that holds.
     */
    private fun startOf(source: Source): Start {
        val bytes = source.bytesAt(0, TITLE_BYTES + 1)
        if (bytes.size <= TITLE_BYTES) return Start(bytes, whole = true)
        var end = TITLE_BYTES
        // A byte that goes on a character of UTF-8 started before it.
        while (
            end > TITLE_BYTES - UTF8_GOING_ON && (bytes[end].toInt() and FIRST_TWO) == GOING_ON
        ) {
            end--
        }
        return Start(bytes.copyOf(end), whole = false)
    }

    /**
     * [text] up to its last whole line, ended as [linesUpTo] ends one, so a heading isn't cut
     * short, unless it has none.
     */
    private fun wholeLinesOf(text: String): String =
        text.substring(0, text.lastIndexOfAny(charArrayOf('\n', '\r')) + 1).ifBlank { text }

    /** The [bytes] of a file read from its start, and whether they're the [whole] of it. */
    private class Start(val bytes: ByteArray, val whole: Boolean)

    /**
     * The HTML page [bytes], from the file called [name], hold, as an HTML parser has to see it: in
     * the encoding it says it's in, or else the one its bytes suggest, and XHTML written as HTML,
     * telling [tick] as that goes on.
     */
    private fun htmlIn(name: String, bytes: ByteArray, tick: () -> Unit = {}): String {
        val text = PlainText.htmlTextOf(bytes)
        // XHTML is XML: an empty element written the XML way, such as <a id="top"/>, would hold
        // the rest of the page if it were read as HTML.
        return if (name.substringAfterLast('.', "").equals("xhtml", ignoreCase = true)) {
            Xhtml.asHtml(text, tick)
        } else {
            text
        }
    }

    /**
     * The bytes [source] reads, for a title whose front matter goes on past the start, or TooBig if
     * there are more than [MAX_DOCUMENT_BYTES].
     */
    private fun bytesOf(source: Source): ByteArray {
        if (source.size > MAX_DOCUMENT_BYTES) throw ConvertException(ConvertFailure.TooBig)
        return source.bytesAt(0, source.size.toInt())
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
     * nodes of it, which it holds all at once, or if the page would be longer than [most]
     * characters, as one whose links say again and again where they lead can be. Tells [read] how
     * much of [markdown] commonmark has read, from 0 to 1, as it parses it, and again as it writes
     * the page.
     */
    private fun htmlOf(
        markdown: String,
        most: Int = MAX_PAGE_CHARS,
        read: (Float) -> Unit = {},
    ): String {
        if (nodesAtMost(markdown) { read(0f) } > MAX_MARKDOWN_NODES) {
            throw ConvertException(ConvertFailure.TooBig)
        }
        val html = BoundedText(most) { read(1f) }
        try {
            RENDERER.render(
                markdownParser { read(1f) }.parseReader(TextReader(markdown, read)),
                html,
            )
        } catch (e: BoundedText.Full) {
            throw ConvertException(ConvertFailure.TooBig, e)
        }
        return html.toString()
    }

    /** The start of [markdown]'s page, as [htmlOf] writes it, up to [most] characters of it. */
    private fun htmlStartOf(markdown: String, most: Int): String {
        val html = BoundedText(most)
        try {
            RENDERER.render(markdownParser {}.parse(markdown), html)
        } catch (_: BoundedText.Full) {
            // The page is cut there, as its start is all that's wanted.
        }
        return html.toString()
    }

    /**
     * A parser of Markdown as GitHub writes it, which tells [tick] each time it has read the words
     * of [TICK_CHARS] more characters of paragraphs and headings, as it does after reading the
     * whole document's blocks. They're read as commonmark reads them itself, by its own parser.
     */
    private fun markdownParser(tick: () -> Unit): MarkdownParser =
        MarkdownParser.builder()
            .extensions(EXTENSIONS)
            .postProcessor(BOXES_IN_PARAGRAPHS)
            .inlineParserFactory { context ->
                val words = InlineParserImpl(context)
                var read = 0L
                var ticked = 0L
                InlineParser { lines, block ->
                    words.parse(lines, block)
                    read += lines.lines.sumOf { it.content.length }
                    if (read - ticked >= TICK_CHARS) {
                        ticked = read
                        tick()
                    }
                }
            }
            .build()

    /**
     * At most how many nodes commonmark makes of [markdown] ([MarkdownNodes]), telling [tick] each
     * time it has counted [TICK_CHARS] more characters.
     */
    private fun nodesAtMost(markdown: String, tick: () -> Unit): Long {
        val nodes = MarkdownNodes()
        var counted = 0L
        var ticked = 0L
        for (line in markdown.lineSequence()) {
            nodes.add(line)
            counted += line.length + 1
            if (counted - ticked >= TICK_CHARS) {
                ticked = counted
                tick()
            }
        }
        return nodes.atMost
    }

    /**
     * As many whole lines of [markdown] from its start as commonmark makes [most] nodes of, then
     * the link reference definitions further down, which a heading up there can use, as many as
     * make [most] nodes more. Lines end as commonmark ends them, in a line feed, a carriage return
     * or both.
     */
    private fun linesUpTo(markdown: String, most: Long): String {
        val nodes = MarkdownNodes()
        var end = 0
        while (end < markdown.length) {
            val next = lineEndAfter(markdown, end)
            nodes.add(markdown.substring(end, next).trimEnd('\n', '\r'))
            if (nodes.atMost > most) break
            end = next
        }
        if (end == markdown.length) return markdown
        val kept = StringBuilder().append(markdown, 0, end).append("\n\n")
        val definitions = MarkdownNodes()
        DEFINITION.forEachIn(markdown.substring(end)) { definition ->
            definitions.add(definition.value)
            if (definitions.atMost <= most) kept.append(definition.value).append('\n')
        }
        return kept.toString()
    }

    /** Where the line of [text] from [start] ends: after its line feed, carriage return or both. */
    private fun lineEndAfter(text: String, start: Int): Int {
        var at = start
        while (at < text.length && text[at] != '\n' && text[at] != '\r') at++
        return when {
            at == text.length -> at
            text[at] == '\r' && at + 1 < text.length && text[at + 1] == '\n' -> at + 2
            else -> at + 1
        }
    }

    /**
     * [html] parsed as a browser parses it, or TooBig if it makes more than [most] elements,
     * counted as they're parsed, so the parser stops once there are. Tells [read] how much of
     * [html] it has read, from 0 to 1, every [REPORT_EVERY] elements, and every [TICK_CHARS]
     * characters, as a big style sheet's or a long run of words go by between elements.
     */
    fun pageOf(html: String, most: Int = MAX_ELEMENTS, read: (Float) -> Unit = {}): Document {
        val reader = TextReader(html, read)
        return StreamParser(Parser.htmlParser()).use { parser ->
            var count = 0
            parser.parse(reader, "").iterator().forEach {
                if (++count > most) throw ConvertException(ConvertFailure.TooBig)
                if (count % REPORT_EVERY == 0) read(reader.read)
            }
            parser.document()
        }
    }

    /** The start of the page [html] makes, as [pageOf] parses it, as far as its [most] elements. */
    private fun pageStartOf(html: String, most: Int): Document =
        StreamParser(Parser.htmlParser()).use { parser ->
            // Each element is in the page once it's parsed.
            parser.parse(html, "").iterator().asSequence().take(most).forEach { _ -> }
            parser.document()
        }

    /**
     * A page's language: as its root says it in HTML or in XML, or else its body, as Word's does;
     * the first that's written as a language tag ([languageTagOf]).
     */
    private fun languageOf(page: Document): String? {
        val root = page.selectFirst("html")
        return listOfNotNull(root?.attr("lang"), root?.attr("xml:lang"), page.body().attr("lang"))
            .firstNotNullOfOrNull(::languageTagOf)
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
    /**
     * A task's box moved into the paragraph after it, as GitHub has it, so that in a loose list it
     * shows beside its words rather than on a line of its own above them.
     */
    private val BOXES_IN_PARAGRAPHS = PostProcessor { document ->
        document.accept(
            object : AbstractVisitor() {
                override fun visit(customNode: CustomNode) {
                    val paragraph = customNode.next
                    if (customNode is TaskListItemMarker && paragraph is Paragraph) {
                        paragraph.prependChild(customNode)
                    } else {
                        visitChildren(customNode)
                    }
                }
            }
        )
        document
    }
    private val RENDERER = HtmlRenderer.builder().extensions(EXTENSIONS).build()

    /**
     * How far reading a document has got once it's read, once Markdown has been made into HTML, and
     * once the page is parsed.
     */
    private const val READ = 0.1f
    private const val MARKED = 0.25f
    private const val PARSED = 0.4f

    /**
     * How much of a document the library reads for its title: all of nearly every one, as a saved
     * web page written on one line or a long front matter can hold the title past its first few
     * kilobytes, and a file's later bytes can say it's not in UTF-8 after all.
     */
    private const val TITLE_BYTES = 256 * 1024

    /**
     * How much of what follows a Markdown document's front matter the library makes a page of for
     * its title, at most, and how much of the page it reads: a title is at the start, and a few
     * hundred kilobytes of list items can make a page of a hundred thousand elements, or a link
     * used again and again one hundreds of times as long as what it's written in.
     */
    private const val TITLE_NODES = 20_000L
    private const val TITLE_PAGE_CHARS = 1024 * 1024
    private const val TITLE_ELEMENTS = 20_000

    /**
     * A link reference definition's first line, which a link anywhere in a document can use, as a
     * heading's `# [Kendai][k]` can one at its end: up to three spaces, then a label on the line.
     */
    private val DEFINITION = Regex("""^ {0,3}\[[^\]\r\n]+\]:[^\r\n]*""", RegexOption.MULTILINE)

    /**
     * How many bytes can go on a character of UTF-8, and how they start: with their first two
     * bits 10.
     */
    private const val UTF8_GOING_ON = 3
    private const val FIRST_TWO = 0xC0
    private const val GOING_ON = 0x80
}

/** Text written up to [most] characters, past which it's [Full], telling [tick] as it grows. */
internal class BoundedText(private val most: Int, private val tick: () -> Unit = {}) : Appendable {
    private val text = StringBuilder()
    private var ticked = 0

    override fun append(csq: CharSequence?): Appendable = append(csq, 0, csq?.length ?: NULL)

    override fun append(csq: CharSequence?, start: Int, end: Int): Appendable {
        if (text.length + end - start > most) throw Full()
        text.append(csq, start, end)
        grown()
        return this
    }

    override fun append(c: Char): Appendable {
        if (text.length + 1 > most) throw Full()
        text.append(c)
        grown()
        return this
    }

    override fun toString(): String = text.toString()

    /** Ticks each time the text has grown by [TICK_CHARS] since it last did. */
    private fun grown() {
        if (text.length - ticked >= TICK_CHARS) {
            ticked = text.length
            tick()
        }
    }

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
 * [text] read as a stream, saying how much of it has been [read], and telling [told] that each time
 * [TICK_CHARS] more of it have been.
 */
private class TextReader(private val text: String, private val told: (Float) -> Unit = {}) :
    Reader() {
    private var at = 0
    private var toldAt = 0

    /** How much of the text has been read, from 0 to 1. */
    val read: Float
        get() = if (text.isEmpty()) 1f else at.toFloat() / text.length

    override fun read(buffer: CharArray, offset: Int, length: Int): Int {
        if (at == text.length) return -1
        val count = minOf(length, text.length - at)
        text.toCharArray(buffer, offset, at, at + count)
        at += count
        if (at - toldAt >= TICK_CHARS || at == text.length) {
            toldAt = at
            told(read)
        }
        return count
    }

    override fun close() = Unit
}

/**
 * At most how many nodes commonmark makes of the lines of Markdown [add]ed so far. Each node but
 * the document and a table's cells starts at a mark: a line's start, or ASCII punctuation, as `-`,
 * `*`, `[` and `|` are, each of which starts two at most, as a line starts a paragraph and its
 * words, or a `-` a list item and its paragraph. A table's rows each have as many cells as its
 * head, however few they're written with: at most as many as a line of it with a `-` divides, until
 * a blank line.
 */
private class MarkdownNodes {
    private var marks = 0L
    private var cells = 0L
    private var width = 0L

    val atMost: Long
        get() = 2 * marks + cells + 2

    fun add(line: String) {
        marks += 1 + line.count { it.code < ASCII && !it.isLetterOrDigit() && !it.isWhitespace() }
        if (line.all { it == ' ' || it == '\t' }) {
            width = 0
        } else {
            if ('-' in line) width = maxOf(width, line.count { it == '|' } + 1L)
            cells += width
        }
    }

    private companion object {
        const val ASCII = 0x80
    }
}

/**
 * How many elements a step of reading a document goes through between reports of how far it's got,
 * each a moment Cancel can stop it at: a few milliseconds' work on a phone.
 */
internal const val REPORT_EVERY = 1000

/** How much text is read or written between reports of how far it's got. */
internal const val TICK_CHARS = 64 * 1024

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
