package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.Epub
import io.github.frankgrobbelaar.kendai.library.local
import java.io.ByteArrayInputStream
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * An EPUB's chapters flattened into one page of Mobipocket's HTML, the way a MOBI holds its text:
 * headings, paragraphs, bold, italic, underline, lists, quotes, line breaks and pictures, and a
 * page break between chapters. What the older readers don't show is left out, styles included.
 *
 * Where a link can point it leaves an anchor mark, and each link to a chapter of the book is a link
 * mark, for [MobiOffsets] to fill in once the bytes have their places.
 */
internal class MobiMarkup(
    private val epub: EpubSource,
    private val images: MobiImages,
    private val progress: (Float) -> Unit,
) {
    private val out = StringBuilder()
    private val chapters = epub.chapters.toSet()
    private val headings = mutableMapOf<String, String>()
    private var path = ""
    private var visible = 0
    private var visibleSinceBreak = false
    private var lineStart = true
    private var spaceWaiting = false
    private var preformatted = false

    /** The links made so far, as the link marks number them. */
    val links = mutableListOf<MobiLink>()

    /** The lines of the contents page, once it's written, each with the link to its place. */
    val contents = mutableListOf<Pair<ContentsEntry, MobiLink>>()

    /** The text of the whole book: its contents, then each chapter, with its marks in. */
    fun write(): String {
        epub.chapters.forEachIndexed { i, chapter ->
            progress(i.toFloat() / epub.chapters.size)
            chapter(chapter)
        }
        val contents = contentsPage()
        return head(contents.isNotEmpty()) + contents + out + MOBI_END
    }

    /** The head, with the guide that says where the contents and the start of the book are. */
    private fun head(hasContents: Boolean): String {
        val start = MobiOffsets.link(link(key(epub.chapters.first(), ""), ""))
        val toc =
            if (hasContents) {
                val at = MobiOffsets.link(link(TOC, ""))
                """<reference type="toc" title="Contents" filepos=$at />"""
            } else {
                ""
            }
        return """<html><head><meta http-equiv="content-type" content="text/html; charset=utf-8"/>""" +
            "<title>${escaped(epub.details.title)}</title><guide>$toc" +
            """<reference type="text" title="Beginning" filepos=$start />""" +
            "</guide></head><body>"
    }

    private fun chapter(chapterPath: String) {
        val bytes = epub.bytesOf(chapterPath) ?: return
        val page = Jsoup.parse(ByteArrayInputStream(bytes), null, "")
        path = chapterPath
        if (visibleSinceBreak) pageBreak()
        out.append(MobiOffsets.anchor(key(chapterPath, "")))
        page.body().childNodes().forEach(::node)
    }

    private fun pageBreak() {
        out.append(PAGE_BREAK)
        visibleSinceBreak = false
        lineStart = true
        spaceWaiting = false
    }

    /** The contents as a page before the book: its own lines if it has them, else its headings. */
    private fun contentsPage(): String {
        val entries =
            epub.contents
                .filter { it.path in chapters }
                .ifEmpty {
                    epub.chapters.mapNotNull { chapter ->
                        headings[chapter]?.let { ContentsEntry(it, chapter, "", 0) }
                    }
                }
        if (entries.isEmpty()) return ""
        val page = StringBuilder(MobiOffsets.anchor(TOC)).append("<h2>Contents</h2>")
        for (entry in entries) {
            val index = link(key(entry.path, entry.fragment), key(entry.path, ""))
            contents += entry to links[index]
            val line = "<p><a filepos=${MobiOffsets.link(index)}>${escaped(entry.title)}</a></p>"
            page.append("<blockquote>".repeat(entry.depth)).append(line)
            page.append("</blockquote>".repeat(entry.depth))
        }
        return page.append(PAGE_BREAK).toString()
    }

    private fun link(key: String, fallback: String): Int {
        links += MobiLink(key, fallback)
        return links.lastIndex
    }

    private fun key(chapter: String, fragment: String) =
        MobiOffsets.withoutMarks("$chapter#$fragment")

    private fun node(node: Node) {
        when (node) {
            is TextNode -> text(node.wholeText)
            is Element -> element(node)
        }
    }

    private fun element(element: Element) {
        if (element.hasAttr("id")) out.append(MobiOffsets.anchor(key(path, element.id())))
        if (element.hasAttr("name")) out.append(MobiOffsets.anchor(key(path, element.attr("name"))))
        when (val tag = element.normalName()) {
            in SKIPPED -> Unit
            "br" -> lineBreak()
            "hr" -> rule()
            "img",
            "image" -> picture(element)
            "svg" -> element.getElementsByTag("image").forEach(::picture)
            "a" -> anchor(element)
            "pre" -> preformatted(element)
            else -> formatted(tag, element)
        }
    }

    /**
     * [element], a tag of text's formatting or layout, as the MOBI has it, or just its children.
     */
    private fun formatted(tag: String, element: Element) {
        when (tag) {
            in KEPT_BLOCKS -> {
                if (tag in HEADINGS) noteHeading(element)
                wrap("<$tag>", "</$tag>", element, block = true)
            }
            in BLOCKS -> {
                val kept = if (hasBlock(element)) "div" else "p"
                wrap("<$kept>", "</$kept>", element, block = true)
            }
            in KEPT_INLINES -> wrap("<$tag>", "</$tag>", element, block = false)
            in BOLD -> wrap("<b>", "</b>", element, block = false)
            in ITALIC -> wrap("<i>", "</i>", element, block = false)
            in UNDERLINE -> wrap("<u>", "</u>", element, block = false)
            else -> {
                // A table's cells run on, a space between.
                if (tag in CELLS) spaceWaiting = !lineStart
                element.childNodes().forEach(::node)
            }
        }
    }

    /**
     * [element]'s children between [open] and [close], or nothing at all if they show nothing, as a
     * paragraph holding only a mark doesn't leave an empty one; its marks stay.
     */
    private fun wrap(open: String, close: String, element: Element, block: Boolean) {
        // A space the text before waits to write goes before the tag, not inside it.
        if (!block && spaceWaiting) out.append(' ')
        if (!block) spaceWaiting = false
        val start = out.length
        val before = visible
        out.append(open)
        if (block) startLine()
        element.childNodes().forEach(::node)
        if (visible == before) {
            val marks = MARKS.findAll(out.substring(start)).joinToString("") { it.value }
            out.setLength(start)
            out.append(marks)
        } else {
            out.append(close)
        }
        if (block) startLine()
    }

    /** The first of a chapter's big headings names it, if the book gives no contents. */
    private fun noteHeading(element: Element) {
        element.text().trim().takeIf { it.isNotEmpty() }?.let { headings.putIfAbsent(path, it) }
    }

    private fun startLine() {
        lineStart = true
        spaceWaiting = false
    }

    private fun hasBlock(element: Element): Boolean =
        element.getAllElements().any { it !== element && it.normalName() in ALL_BLOCKS }

    /** A `pre`'s lines are kept as lines. */
    private fun preformatted(element: Element) {
        preformatted = true
        wrap("<p>", "</p>", element, block = true)
        preformatted = false
    }

    private fun text(raw: String) {
        for (c in MobiOffsets.withoutMarks(raw)) {
            when {
                c == '\n' && preformatted -> lineBreak()
                c.isWhitespace() && c != NO_BREAK_SPACE -> spaceWaiting = !lineStart
                c < ' ' -> Unit
                else -> {
                    if (spaceWaiting) out.append(' ')
                    spaceWaiting = false
                    out.append(escaped(c))
                    shown()
                }
            }
        }
    }

    private fun shown() {
        lineStart = false
        visible++
        visibleSinceBreak = true
    }

    private fun lineBreak() {
        out.append("<br/>")
        startLine()
        visible++
        visibleSinceBreak = true
    }

    private fun rule() {
        out.append("<hr/>")
        startLine()
        visible++
        visibleSinceBreak = true
    }

    private fun picture(element: Element) {
        val href =
            element.attributes().firstOrNull { local(it.key) in SOURCES }?.value?.trim().orEmpty()
        if (href.isEmpty() || EXTERNAL.containsMatchIn(href)) return
        val number = images.numberOf(Epub.resolve(path, href)) ?: return
        val alt = element.attr("alt").trim()
        out.append("<img recindex=\"").append(number.toString().padStart(RECORD_DIGITS, '0'))
        out.append('"')
        if (alt.isNotEmpty()) out.append(" alt=\"").append(escaped(alt)).append('"')
        out.append("/>")
        shown()
    }

    private fun anchor(element: Element) {
        val href = element.attr("href").trim()
        when {
            href.isEmpty() -> element.childNodes().forEach(::node)
            EXTERNAL.containsMatchIn(href) ->
                wrap("<a href=\"${escaped(href)}\">", "</a>", element, block = false)
            else -> internalLink(element, href)
        }
    }

    /** A link to a place in the book is a link mark; one to anything else shows only its text. */
    private fun internalLink(element: Element, href: String) {
        val file = href.substringBefore('#')
        val target = if (file.isEmpty()) path else Epub.resolve(path, file)
        if (target !in chapters) {
            element.childNodes().forEach(::node)
            return
        }
        val fragment = Epub.percentDecoded(href.substringAfter('#', ""))
        val mark = MobiOffsets.link(link(key(target, fragment), key(target, "")))
        wrap("<a filepos=$mark>", "</a>", element, block = false)
    }

    private fun escaped(text: String): String = buildString { text.forEach { append(escaped(it)) } }

    private fun escaped(c: Char): String =
        when (c) {
            '&' -> "&amp;"
            '<' -> "&lt;"
            '>' -> "&gt;"
            '"' -> "&quot;"
            else -> c.toString()
        }

    private companion object {
        const val TOC = "toc"
        const val PAGE_BREAK = "<mbp:pagebreak/>"
        const val NO_BREAK_SPACE = '\u00A0'
        const val RECORD_DIGITS = 5
        val SOURCES = setOf("src", "href")
        val EXTERNAL = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
        val MARKS = Regex("[\uE000][^\uE001]*[\uE001]")
        val HEADINGS = setOf("h1", "h2", "h3")
        val SKIPPED = setOf("script", "style", "head", "title", "meta", "link", "audio", "video")
        val KEPT_BLOCKS =
            setOf("h1", "h2", "h3", "h4", "h5", "h6", "ul", "ol", "li", "blockquote", "p")
        val BLOCKS =
            setOf(
                "div",
                "section",
                "article",
                "aside",
                "header",
                "footer",
                "nav",
                "main",
                "figure",
                "figcaption",
                "dl",
                "dt",
                "dd",
                "address",
                "table",
                "tr",
                "caption",
                "hgroup",
            )
        val ALL_BLOCKS = KEPT_BLOCKS + BLOCKS + "pre"
        val KEPT_INLINES = setOf("sup", "sub")
        val BOLD = setOf("b", "strong")
        val ITALIC = setOf("i", "em", "cite", "dfn", "var")
        val UNDERLINE = setOf("u", "ins")
        val CELLS = setOf("td", "th")
    }
}

/** How a MOBI's text ends, after its last chapter. */
internal const val MOBI_END = "</body></html>"
