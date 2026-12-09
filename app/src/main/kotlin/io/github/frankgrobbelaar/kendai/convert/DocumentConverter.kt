package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.BookDetails
import io.github.frankgrobbelaar.kendai.library.PlainText
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import org.commonmark.ext.gfm.tables.TablesExtension
import org.commonmark.parser.Parser as MarkdownParser
import org.commonmark.renderer.html.HtmlRenderer
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * Writes a Markdown or HTML document up as web pages. Markdown becomes HTML through commonmark,
 * with GitHub's tables. HTML is parsed by jsoup as the HTML standard says, as a browser with
 * scripts turned off would, and XHTML too, once the elements it writes empty the XML way are
 * written as HTML's. Only what [BodyCopy] keeps of the page's body comes into the book, and only
 * what [DocumentStyles] keeps of its styles, so nothing in it runs or fetches anything. It's split
 * into chapters at its top headings, and its headings, to the third level, make the contents.
 */
internal object DocumentConverter {
    /**
     * Reads the Markdown document in [file], in the encoding it's in, telling [report] how far it
     * got, from 0 to 1.
     */
    fun readMarkdown(file: File, report: (Float) -> Unit = {}): WebBook {
        val bytes = file.readBytes()
        val page = Jsoup.parse(RENDERER.render(MARKDOWN.parse(PlainText.textOf(bytes))))
        report(PARSED)
        val title = page.body().selectFirst("h1")?.text()
        return DocumentWriter(file, bytes, page, title, language = null, report).write()
    }

    /**
     * Reads the HTML page in [file], in the encoding it says it's in, or else the one its bytes
     * suggest, telling [report] how far it got, from 0 to 1.
     */
    fun readHtml(file: File, report: (Float) -> Unit = {}): WebBook {
        val bytes = file.readBytes()
        val text = PlainText.htmlTextOf(bytes)
        // XHTML is XML: an empty element written the XML way, such as <a id="top"/>, would hold
        // the rest of the page if it were read as HTML.
        val xhtml = file.extension.equals("xhtml", ignoreCase = true)
        val page = Jsoup.parse(if (xhtml) Xhtml.asHtml(text) else text)
        report(PARSED)
        val title = page.title().ifBlank { page.body().selectFirst("h1")?.text() }
        return DocumentWriter(file, bytes, page, title, languageOf(page), report).write()
    }

    /** A page's language, as its root says it in HTML or in XML, or else its body, as Word's. */
    private fun languageOf(page: Document): String? {
        val root = page.selectFirst("html")
        return listOfNotNull(root?.attr("lang"), root?.attr("xml:lang"), page.body().attr("lang"))
            .firstOrNull { it.isNotBlank() }
    }

    private val EXTENSIONS = listOf(TablesExtension.create())
    private val MARKDOWN = MarkdownParser.builder().extensions(EXTENSIONS).build()
    private val RENDERER = HtmlRenderer.builder().extensions(EXTENSIONS).build()
}

/**
 * Writes up a document read as an HTML [page], from [file]'s [bytes], telling [report] how far it
 * got.
 */
private class DocumentWriter(
    private val file: File,
    private val bytes: ByteArray,
    private val page: Document,
    title: String?,
    language: String?,
    private val report: (Float) -> Unit,
) {
    private val title = title?.trim().orEmpty().ifEmpty { BookDetails.titleFromName(file.name) }
    private val language = language?.trim().orEmpty().ifEmpty { UNKNOWN_LANGUAGE }

    fun write(): WebBook {
        // The page's own styles go into the book's style sheet, after kendai's.
        val styles = DocumentStyles.of(page)
        val folder = file.absoluteFile.parentFile ?: File(".")
        val copy = BodyCopy(folder, file.name) { report(PARSED + (COPIED - PARSED) * it) }
        val body = copy.of(page.body())
        report(COPIED)
        nameHeadings(body)
        val parts = partsOf(body)
        val names = parts.indices.map(::chapterName)
        relink(body, targetsOf(parts, names))
        val chapters = parts.mapIndexed { i, part ->
            report(COPIED + (1 - COPIED) * i / parts.size)
            Chapter(names[i], titleOf(i, part), xhtmlOf(part))
        }
        return WebBook(
            details = WebDetails(title, identifierOf(bytes), language),
            chapters = chapters,
            resources = copy.pictures,
            contents = contentsOf(parts, names),
            style = DOCUMENT_STYLE + styles,
        )
    }

    /**
     * Gives every heading in [body] without an id one, as GitHub does, so links and the contents
     * can point at it: its words, and a number after them for the second with the same words and
     * on, past any id the page has already.
     */
    private fun nameHeadings(body: Element) {
        val taken = body.select("[id]").mapTo(mutableSetOf()) { it.id() }
        val counts = mutableMapOf<String, Int>()
        for (heading in body.select(HEADINGS).filter { it.id().isEmpty() }) {
            val base = slugOf(heading.text()).ifEmpty { "heading" }
            var count = counts[base] ?: 0
            var id = if (count == 0) base else "$base-$count"
            while (id in taken) id = "$base-${++count}"
            counts[base] = count + 1
            taken += id
            heading.id(id)
        }
    }

    /**
     * [body] in chapters, split at its top headings that come more than once, as a document's
     * sections' do, whether they're the body's own or those of an element that wraps the whole
     * document, as a Word document's section does. A page whose headings are all inside parts of
     * its layout is one chapter.
     */
    private fun partsOf(body: Element): List<List<Node>> {
        val whole = listOf(body.childNodes().toList())
        val nodes = generateSequence(body) { it.loneWrapper() }.last().childNodes()
        val tag =
            SPLIT_AT.firstOrNull { tag -> nodes.count { it.isElement(tag) } > 1 } ?: return whole
        val parts = splitAt(tag, nodes)
        return if (parts.size > 1) parts else whole
    }

    /**
     * [nodes] split at each [tag] heading. A heading with nothing shown before the next, as a
     * document's title often is, starts the chapter after it, as does whatever shows nothing, such
     * as an anchor; headings at the very end, with nothing after them, end the last chapter.
     */
    private fun splitAt(tag: String, nodes: List<Node>): List<List<Node>> {
        val parts = mutableListOf<List<Node>>()
        var held = mutableListOf<Node>()
        var shows = false
        for (node in nodes) {
            if (shows && node.isElement(tag)) {
                parts += held
                held = mutableListOf()
                shows = false
            }
            held += node
            shows = shows || node.showsBesidesHeadings()
        }
        if (shows || parts.isEmpty()) parts += held
        else parts[parts.lastIndex] = parts.last() + held
        return parts
    }

    /** Where each id is: its chapter and itself, as a link within the book points at it. */
    private fun targetsOf(parts: List<List<Node>>, names: List<String>): Map<String, String> =
        buildMap {
            parts.forEachIndexed { i, part ->
                for (node in part.filterIsInstance<Element>()) {
                    for (target in node.getElementsByAttribute("id")) {
                        putIfAbsent(target.id(), "${names[i]}#${target.id()}")
                    }
                }
            }
        }

    /**
     * Points each link to a place in the document at that place in its chapter, whether the link
     * gives its id as it is or %-escaped; one to a place there isn't is left as its words.
     */
    private fun relink(body: Element, targets: Map<String, String>) {
        for (link in body.select("a[href^=#]")) {
            val id = link.attr("href").drop(1)
            val target = targets[id] ?: targets[percentDecoded(id)]
            if (target != null) link.attr("href", target)
            else link.tagName("span").removeAttr("href")
        }
    }

    /** A chapter's title: its first heading, else the document's for the first, else its number. */
    private fun titleOf(index: Int, part: List<Node>): String {
        val heading = part.filterIsInstance<Element>().firstOrNull { it.isHeading() }
        return heading?.text()?.trim()?.ifEmpty { null }
            ?: if (index == 0) title else "${index + 1}"
    }

    /** [nodes] as XHTML, or as their words if they won't make XML however they're written. */
    private fun xhtmlOf(nodes: List<Node>): String {
        val xhtml = Xhtml.withoutRefused(nodes.joinToString("") { it.outerHtml() })
        return if (Xhtml.isWellFormed(PageParts(KENDAI_STYLES, "", xhtml))) {
            xhtml
        } else {
            "<p>${escape(nodes.joinToString(" ") { it.wordsOf() }.trim())}</p>"
        }
    }

    /**
     * The contents: the document's headings to the third level, each under the one before it of a
     * higher level; or the document's title, if it has none.
     */
    private fun contentsOf(parts: List<List<Node>>, names: List<String>): List<ContentsLine> {
        val headings = parts.flatMapIndexed { i, part ->
            val first = part.firstOrNull { it is Element }
            part
                .filterIsInstance<Element>()
                .flatMap { it.select(CONTENTS) }
                .filter { it.text().isNotBlank() }
                .map { heading ->
                    val href = if (heading === first) names[i] else "${names[i]}#${heading.id()}"
                    Heading(heading.normalName()[1].digitToInt(), heading.text().trim(), href)
                }
        }
        if (headings.isEmpty()) return listOf(ContentsLine(title, names.first()))
        val top = mutableListOf<Branch>()
        val open = ArrayDeque<Branch>()
        for (heading in headings) {
            while (open.isNotEmpty() && open.last().heading.level >= heading.level) {
                open.removeLast()
            }
            val branch = Branch(heading)
            (open.lastOrNull()?.under ?: top) += branch
            open += branch
        }
        return top.map { it.line() }
    }
}

/** A heading for the contents: how deep it is, its words, and where it is in the book. */
private class Heading(val level: Int, val title: String, val href: String)

/** A heading with the ones under it, as the contents are being put together. */
private class Branch(val heading: Heading) {
    val under = mutableListOf<Branch>()

    fun line(): ContentsLine = ContentsLine(heading.title, heading.href, under.map { it.line() })
}

/** Whether this is a [tag] element. */
private fun Node.isElement(tag: String): Boolean = this is Element && normalName() == tag

/** Whether this is a heading, of any level. */
private fun Node.isHeading(): Boolean = this is Element && normalName() in HEADING_TAGS

/**
 * Whether this node shows something besides headings: words, or a picture, a drawing, an equation
 * or a table. An empty anchor or a line break shows nothing.
 */
private fun Node.showsBesidesHeadings(): Boolean =
    when (this) {
        is TextNode -> !isBlank
        is Element -> !isHeading() && (hasText() || `is`(SHOWN) || selectFirst(SHOWN) != null)
        else -> false
    }

/**
 * The one element this holds, besides blank text, if it's one that wraps a whole document, as a
 * Word document's section or an exported page's article does.
 */
private fun Element.loneWrapper(): Element? =
    (childNodes().singleOrNull { !(it is TextNode && it.isBlank) } as? Element)?.takeIf {
        it.normalName() in WRAPPERS
    }

/** This node's words, as plain text. */
private fun Node.wordsOf(): String =
    when (this) {
        is Element -> text()
        is TextNode -> text()
        else -> ""
    }

/** A heading's id as GitHub makes it from its words, so links written for GitHub find it. */
private fun slugOf(words: String): String =
    words
        .lowercase()
        .filter { it.isLetterOrDigit() || it == ' ' || it == '-' || it == '_' }
        .replace(' ', '-')

/** An id for a document made from its bytes, so the same document keeps one. */
private fun identifierOf(bytes: ByteArray): String =
    "urn:uuid:${UUID.nameUUIDFromBytes(MessageDigest.getInstance("SHA-1").digest(bytes))}"

/** How far reading a document has got once it's parsed, and once its body is copied. */
private const val PARSED = 0.4f
private const val COPIED = 0.6f

private const val UNKNOWN_LANGUAGE = "und"

private val HEADING_TAGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")
private val HEADINGS = HEADING_TAGS.joinToString(", ")

/** The headings the contents list. */
private const val CONTENTS = "h1, h2, h3"

/** The headings a document can be split into chapters at, the top level first. */
private val SPLIT_AT = listOf("h1", "h2", "h3")

/** The elements that can wrap a whole document. */
private val WRAPPERS = setOf("div", "section", "article", "main")

/** What shows in a chapter without words. */
private const val SHOWN = "img, svg, math, table"

/** Kendai's few styles for what documents hold and books rarely do: tables and code. */
private const val DOCUMENT_STYLE =
    """table { border-collapse: collapse; margin: 1em 0; }
th, td { border: 1px solid currentColor; padding: 0.25em 0.5em; text-align: start; }
pre { white-space: pre-wrap; overflow-wrap: anywhere; }
code, pre { font-family: monospace; }
blockquote { margin: 1em 1.5em; }
"""
