package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.Epub
import io.github.frankgrobbelaar.kendai.library.local
import java.io.ByteArrayInputStream
import kotlin.math.roundToInt
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * An EPUB's chapters flattened into one page of Mobipocket's HTML, the way a MOBI holds its text:
 * headings, paragraphs, lists, quotes, tables, line breaks and pictures, and a page break between
 * chapters. What the book's tags and CSS say that a MOBI can show ([MobiStyles]) is written as the
 * older readers know it: bold, italic, underline, strike and font sizes as tags, a block's
 * alignment, the space above it and its first line's indent as its `align`, `height` and `width`, a
 * left margin as `blockquote`s, and page breaks. What they don't show is left out.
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
    private val sheets = mutableMapOf<String, MobiSheet>()
    private var styles = MobiStyles(emptyList())
    private var path = ""

    /** How far through the book it's got, and how many elements it has styled. */
    private var done = 0f
    private var styled = 0
    private var visible = 0
    private var visibleSinceBreak = false
    private var lineStart = true
    private var spaceWaiting = false
    private var preformatted = false
    private var inTable = false

    /** How the text looks in the tags written around it so far. */
    private var shown = MobiStyle()

    /** The space the last block wants below it, which the next puts above itself, in ems. */
    private var spaceBelow: Float? = null

    /** The links made so far, as the link marks number them. */
    val links = mutableListOf<MobiLink>()

    /** The lines of the contents page, once it's written, each with the link to its place. */
    val contents = mutableListOf<Pair<ContentsEntry, MobiLink>>()

    /** The text of the whole book: its contents, then each chapter, with its marks in. */
    fun write(): String {
        epub.chapters.forEachIndexed { i, chapter ->
            done = i.toFloat() / epub.chapters.size
            progress(done)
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
        styles = MobiStyles(sheetsOf(page), ::onStyled)
        spaceBelow = null
        if (visibleSinceBreak) pageBreak()
        out.append(MobiOffsets.anchor(key(chapterPath, "")))
        page.body().childNodes().forEach(::node)
    }

    /**
     * The style sheets [page] links to and holds, in order; each file is read once for the book.
     */
    private fun sheetsOf(page: Document): List<MobiSheet> =
        page.select("link[rel=stylesheet][href], style").map { element ->
            if (element.normalName() == "style") {
                MobiSheet(element.data())
            } else {
                val sheet = Epub.resolve(path, element.attr("href"))
                sheets.getOrPut(sheet) {
                    MobiSheet(epub.bytesOf(sheet)?.decodeToString().orEmpty())
                }
            }
        }

    /**
     * Says again how far it's got every so often as a chapter's elements are styled, so a
     * conversion stopped in a long chapter with a long style sheet stops there.
     */
    private fun onStyled() {
        if (++styled % SAY_EVERY == 0) progress(done)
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
        val tag = element.normalName()
        if (tag in SKIPPED) {
            marks(element)
            return
        }
        val style = styles.of(element)
        // An element CSS doesn't show is left out, but a link to it still lands where it was.
        if (style.display == HIDDEN) {
            marks(element)
            return
        }
        // The element starts after the break before it, so a link to it lands on its page.
        pageBreakIf(style.breakBefore)
        marks(element)
        when (tag) {
            "br" -> lineBreak()
            "hr" -> rule()
            "img",
            "image" -> picture(element)
            "svg" -> element.getElementsByTag("image").forEach(::picture)
            "a" -> anchor(element, style)
            "pre" -> preformatted(element)
            "table" -> if (inTable) formatted(tag, element, style) else table(element, style)
            else -> formatted(tag, element, style)
        }
        pageBreakIf(style.breakAfter)
    }

    /** A page break, if the book's styles want one here and the page has something on it. */
    private fun pageBreakIf(wanted: Boolean) {
        if (wanted && visibleSinceBreak) pageBreak()
    }

    /** The anchor marks for where in [element] a link can point. */
    private fun marks(element: Element) {
        if (element.hasAttr("id")) out.append(MobiOffsets.anchor(key(path, element.id())))
        if (element.hasAttr("name")) out.append(MobiOffsets.anchor(key(path, element.attr("name"))))
    }

    /**
     * [element], a tag of text's formatting or layout, as the MOBI has it, or just its children.
     */
    private fun formatted(tag: String, element: Element, style: MobiStyle) {
        when {
            tag in KEPT_BLOCKS ->
                // A list CSS shows without markers, as a contents page's often is, is plain blocks.
                if (tag in LISTS && style.listStyle == NO_MARKERS) plainBlock(element, style)
                else block(tag, element, style, hasBlock(element))
            tag in BLOCKS -> plainBlock(element, style)
            // A line of a poem, say, that CSS shows as a block of its own.
            style.display == BLOCK -> plainBlock(element, style)
            tag in KEPT_INLINES -> inline("<$tag>", "</$tag>", element, style)
            else -> {
                // The cells of a table in another's run on, a space between.
                if (tag in CELLS) spaceWaiting = !lineStart
                inline("", "", element, style)
            }
        }
    }

    /** [element] as a `div` if it holds blocks, else as a `p`. */
    private fun plainBlock(element: Element, style: MobiStyle) {
        val holdsBlocks = hasBlock(element)
        block(if (holdsBlocks) "div" else "p", element, style, holdsBlocks)
    }

    /**
     * [element] as the block [kept], with what [style] says of it: its alignment, the space above
     * it and its first line's indent as attributes, its left margin as `blockquote`s around it,
     * and, if it [holdsBlocks] not, its text's look as tags inside it, which otherwise those blocks
     * have.
     */
    private fun block(kept: String, element: Element, style: MobiStyle, holdsBlocks: Boolean) {
        if (kept in HEADINGS) noteHeading(element)
        // CSS lets the space below a block and the space above the next share the gap.
        val above = listOfNotNull(style.above, spaceBelow).maxOrNull()
        spaceBelow = null
        // A heading is bold already.
        val outer = if (kept in BOLD_BLOCKS) shown.copy(bold = true) else shown
        val tags = if (holdsBlocks) emptyList() else tagsFor(style, outer)
        val attributes = attributesOf(kept, element, style, above, indent = !holdsBlocks)
        val quotes = quotesFor(kept, style)
        val before = shown
        if (!holdsBlocks) shown = outer.showing(style)
        wrap(
            "<blockquote>".repeat(quotes) + "<$kept$attributes>" + opening(tags),
            closing(tags) + "</$kept>" + "</blockquote>".repeat(quotes),
            element,
            block = true,
        )
        shown = before
        spaceBelow = listOfNotNull(spaceBelow, style.below).maxOrNull()
    }

    /**
     * How many `blockquote`s give the block [kept] the left margin [style] says: none for a list's
     * item, which its list indents, and fewer for a list or a quote, which a MOBI indents by itself
     * about as far as CSS does.
     */
    private fun quotesFor(kept: String, style: MobiStyle): Int =
        when (kept) {
            "li" -> 0
            in INDENTED -> style.levels(own = CSS_INDENT)
            else -> style.levels()
        }

    /**
     * The attributes of [element] as the block [kept]: its alignment, the space [above] it, its
     * first line's indent if it has an [indent], and where an ordered list starts and how it
     * counts.
     */
    private fun attributesOf(
        kept: String,
        element: Element,
        style: MobiStyle,
        above: Float?,
        indent: Boolean,
    ): String = buildString {
        style.align?.let { append(" align=\"$it\"") }
        above?.let { append(" height=\"${lengthOf(it)}\"") }
        if (indent) style.indent?.let { append(" width=\"${lengthOf(it)}\"") }
        when (kept) {
            "ol" -> {
                element.attr("start").trim().toIntOrNull()?.let { append(" start=\"$it\"") }
                // The book's CSS, if it says how a list counts, outweighs the list's `type`.
                val type = style.numbers ?: element.attr("type").trim().takeIf { it in NUMBERS }
                type?.let { append(" type=\"$it\"") }
            }
            "li" -> element.attr("value").trim().toIntOrNull()?.let { append(" value=\"$it\"") }
        }
    }

    /** [ems] as a MOBI's lengths are: whole ems, or else points, 12 to the em. */
    private fun lengthOf(ems: Float): String {
        val whole = ems.roundToInt()
        return if (whole != 0 && ems == whole.toFloat()) "${whole}em"
        else "${(ems * POINTS_PER_EM).roundToInt()}pt"
    }

    /**
     * [element]'s children between [open] and [close], in the tags that show what [style] turns on
     * that the text around it doesn't show.
     */
    private fun inline(open: String, close: String, element: Element, style: MobiStyle) {
        val tags = tagsFor(style, shown)
        if (open.isEmpty() && tags.isEmpty() && style.smallCaps == shown.smallCaps) {
            element.childNodes().forEach(::node)
            return
        }
        val before = shown
        shown = shown.showing(style)
        wrap(open + opening(tags), closing(tags) + close, element, block = false)
        shown = before
    }

    /** The tags for what [style] shows that [outer] doesn't: its size, bold, italic and lines. */
    private fun tagsFor(style: MobiStyle, outer: MobiStyle): List<String> = buildList {
        if (style.fontSize != outer.fontSize) add("font size=\"${style.fontSize}\"")
        if (style.bold && !outer.bold) add("b")
        if (style.italic && !outer.italic) add("i")
        if (style.underline && !outer.underline) add("u")
        if (style.strike && !outer.strike) add("s")
    }

    private fun opening(tags: List<String>) = tags.joinToString("") { "<$it>" }

    private fun closing(tags: List<String>) =
        tags.asReversed().joinToString("") { "</${it.substringBefore(' ')}>" }

    /**
     * [table] as a table, after its caption: its rows and their cells, each aligned as the book
     * aligns it. A table in another's cell, which a MOBI can't show, has its cells run on.
     */
    private fun table(table: Element, style: MobiStyle) {
        table.children().filter { it.normalName() == "caption" }.forEach(::node)
        inTable = true
        val start = out.length
        val before = visible
        val bordered = style.border || (table.attr("border").trim().toIntOrNull() ?: 0) > 0
        out.append(if (bordered) "<table border=\"1\">" else "<table>")
        for (row in rowsOf(table)) {
            marks(row)
            out.append("<tr>")
            row.children().filter { it.normalName() in CELLS }.forEach(::cell)
            out.append("</tr>")
        }
        out.append("</table>")
        startLine()
        if (visible == before) keepMarks(start)
        inTable = false
    }

    /** [table]'s rows, those in its head, body and foot among them, in order. */
    private fun rowsOf(table: Element): List<Element> =
        table.children().flatMap { child ->
            when (child.normalName()) {
                "tr" -> listOf(child)
                in ROW_GROUPS -> child.children().filter { it.normalName() == "tr" }
                else -> emptyList()
            }
        }

    /** A cell, written even if it's empty, so the cells after it stay in their columns. */
    private fun cell(cell: Element) {
        marks(cell)
        val tag = cell.normalName()
        val style = styles.of(cell)
        out.append('<').append(tag).append(cellAttributesOf(cell, style)).append('>')
        startLine()
        // A header cell is bold already.
        val outer = if (tag == "th") shown.copy(bold = true) else shown
        val tags = tagsFor(style, outer)
        val before = shown
        shown = outer.showing(style)
        out.append(opening(tags))
        cell.childNodes().forEach(::node)
        out.append(closing(tags)).append("</").append(tag).append('>')
        shown = before
        startLine()
    }

    /** How many columns and rows [cell] spans, and where its text sits in it. */
    private fun cellAttributesOf(cell: Element, style: MobiStyle): String = buildString {
        for (span in SPANS) {
            cell
                .attr(span)
                .trim()
                .toIntOrNull()
                ?.takeIf { it > 1 }
                ?.let {
                    append(" $span=\"$it\"")
                }
        }
        val align = cell.attr("align").trim().lowercase().takeIf { it in ALIGNS } ?: style.align
        align?.let { append(" align=\"$it\"") }
        val valign = cell.attr("valign").trim().lowercase().takeIf { it in VALIGNS } ?: style.valign
        valign?.let { append(" valign=\"$it\"") }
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
        if (visible == before) keepMarks(start) else out.append(close)
        if (block) startLine()
    }

    /** Takes back what was written from [start], as it shows nothing, but for its marks. */
    private fun keepMarks(start: Int) {
        val marks = MARKS.findAll(out.substring(start)).joinToString("") { it.value }
        out.setLength(start)
        out.append(marks)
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
        element.getAllElements().any {
            it !== element && (it.normalName() in ALL_BLOCKS || styles.of(it).display == BLOCK)
        }

    /** A `pre`'s lines are kept as lines. */
    private fun preformatted(element: Element) {
        preformatted = true
        wrap("<p>", "</p>", element, block = true)
        preformatted = false
    }

    /**
     * [raw] text, its spaces as HTML shows them; in small capitals, its small letters as capitals
     * in type a size smaller.
     */
    private fun text(raw: String) {
        var small = false
        for (c in MobiOffsets.withoutMarks(raw)) {
            when {
                c == '\n' && preformatted -> lineBreak()
                c.isWhitespace() && c != NO_BREAK_SPACE -> spaceWaiting = !lineStart
                c < ' ' -> Unit
                else -> {
                    if (spaceWaiting) out.append(' ')
                    spaceWaiting = false
                    val lower = shown.smallCaps && c.isLowerCase()
                    if (lower != small) out.append(if (lower) smaller() else "</font>")
                    small = lower
                    out.append(escaped(if (lower) c.uppercaseChar() else c))
                    shown()
                }
            }
        }
        if (small) out.append("</font>")
    }

    /** A `font` tag for type a size smaller than the text's, as small capitals' is. */
    private fun smaller() = "<font size=\"${(shown.fontSize - 1).coerceAtLeast(1)}\">"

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

    private fun anchor(element: Element, style: MobiStyle) {
        val href = element.attr("href").trim()
        when {
            href.isEmpty() -> inline("", "", element, style)
            EXTERNAL.containsMatchIn(href) ->
                inline("<a href=\"${escaped(href)}\">", "</a>", element, style)
            else -> internalLink(element, href, style)
        }
    }

    /** A link to a place in the book is a link mark; one to anything else shows only its text. */
    private fun internalLink(element: Element, href: String, style: MobiStyle) {
        val file = href.substringBefore('#')
        val target = if (file.isEmpty()) path else Epub.resolve(path, file)
        if (target !in chapters) {
            inline("", "", element, style)
            return
        }
        val fragment = Epub.percentDecoded(href.substringAfter('#', ""))
        val mark = MobiOffsets.link(link(key(target, fragment), key(target, "")))
        inline("<a filepos=$mark>", "</a>", element, style)
    }

    /** [text] as HTML writes it, without the characters the marks are made of. */
    private fun escaped(text: String): String = buildString {
        MobiOffsets.withoutMarks(text).forEach { append(escaped(it)) }
    }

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
        const val POINTS_PER_EM = 12f
        val SOURCES = setOf("src", "href")
        val EXTERNAL = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*:")
        val MARKS = Regex("[\uE000][^\uE001]*[\uE001]")
        val HEADINGS = setOf("h1", "h2", "h3")
        val BOLD_BLOCKS = setOf("h1", "h2", "h3", "h4", "h5", "h6")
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
                "center",
            )
        val ALL_BLOCKS = KEPT_BLOCKS + BLOCKS + "pre"
        val LISTS = setOf("ol", "ul", "li")
        val INDENTED = setOf("ol", "ul", "blockquote")
        const val NO_MARKERS = "none"
        const val HIDDEN = "none"
        const val BLOCK = "block"

        /** How many elements are styled between each time it says how far it's got. */
        const val SAY_EVERY = 64
        val KEPT_INLINES = setOf("sup", "sub")
        val CELLS = setOf("td", "th")
        val ROW_GROUPS = setOf("thead", "tbody", "tfoot")
        val SPANS = listOf("colspan", "rowspan")
        val NUMBERS = setOf("1", "a", "A", "i", "I")
        val ALIGNS = setOf("left", "center", "right", "justify")
        val VALIGNS = setOf("top", "middle", "bottom")
    }
}

/** How a MOBI's text ends, after its last chapter. */
internal const val MOBI_END = "</body></html>"
