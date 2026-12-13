package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.BookDetails
import java.io.File
import java.util.Locale
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.Evaluator
import org.jsoup.select.NodeFilter
import org.jsoup.select.NodeTraversor
import org.jsoup.select.NodeVisitor
import org.jsoup.select.QueryParser

/**
 * Writes up a document read as an HTML [page], from [file], as a book, telling [report] how far it
 * got, from 0 to 1. Only what [BodyCopy] keeps of the page's body comes into the book, and only
 * what [DocumentStyles] keeps of its styles, so nothing in it runs or fetches anything.
 *
 * Its ids are made ones XHTML can have, each on one element. A heading inside another isn't one;
 * each heading's words are read once, and cut short if they're long. The headings, to the third
 * level, make the contents, and the top ones that come more than once split it into chapters,
 * through the plain wrappers exporters put around a document or its sections, each chapter keeping
 * copies of the wrappers it was split from, until they come to [MAX_WRAPPER_CHARS]. Every chapter
 * keeps the page's direction and language, and a page written right to left turns right to left.
 */
internal class DocumentWriter(
    private val file: File,
    private val identifier: String,
    private val page: Document,
    /** The document's own title, as its `<title>` or its front matter gives it. */
    given: String?,
    language: String?,
    private val report: (Float) -> Unit,
) {
    private val title = titleOf(given, page) ?: BookDetails.titleFromName(file.name)
    private val language = language?.trim().orEmpty().ifEmpty { UNKNOWN_LANGUAGE }

    /** How far the writing has got, told again as a long step goes on, so Cancel holds. */
    private var done = 0f

    /** How many characters the copies of wrappers the chapters have been given come to. */
    private var wrapped = 0

    /** How many steps of the walks through the page there have been, as [step] counts them. */
    private var steps = 0

    fun write(): WebBook {
        // The page's own style sheets each go into a file of their own, after kendai's, so none
        // can run into the next.
        val sheets = DocumentStyles.of(page, ::tick)
        val head = stylesWith(sheets.size)
        val folder = file.absoluteFile.parentFile ?: File(".")
        val copy = BodyCopy(folder, file.name) { told(COPIED * it) }
        val body = copy.of(page.body())
        told(COPIED)
        val renamed = UniqueIds.of(body, ::tick)
        val headings = headingsIn(body, ::step)
        nameHeadings(headings, body)
        val parts = partsOf(body, headings)
        val names = parts.indices.map(::chapterName)
        relink(body, renamed, targetsOf(parts, ::step), names)
        val byElement = headings.associateBy { it.element }
        val inParts = parts.map { headingsIn(it, byElement, ::step) }
        val direction = directionIn(page)
        val attributes = bodyAttributesOf(page, direction)
        val chapters = parts.mapIndexed { i, part ->
            told(COPIED + (1 - COPIED) * i / parts.size)
            val chapterTitle = inParts[i].firstOrNull()?.words?.ifEmpty { null }
            Chapter(
                names[i],
                chapterTitle ?: if (i == 0) title else "${i + 1}",
                xhtmlOf(part, body, attributes, head),
                head = head,
                bodyAttributes = attributes,
            )
        }
        return WebBook(
            details = WebDetails(title, identifier, language, rightToLeft = direction == "rtl"),
            chapters = chapters,
            resources = copy.pictures,
            contents = contentsOf(parts, inParts, names, title),
            style = DOCUMENT_STYLE,
            sheets = sheets,
        )
    }

    /** Tells how far the writing has got. */
    private fun told(fraction: Float) {
        done = fraction
        report(fraction)
    }

    /** Tells again how far the writing has got, as a long step goes on. */
    private fun tick() = report(done)

    /**
     * Counts a step of a walk through the page, telling again how far the writing has got every
     * [REPORT_EVERY] steps, so Cancel holds through a page of many headings or links.
     */
    private fun step() {
        if (++steps % REPORT_EVERY == 0) tick()
    }

    /**
     * Gives every heading without an id one, as GitHub does, so links and the contents can point at
     * it: its words, and a number after them for the second with the same words and on, past any id
     * in [body] already.
     */
    private fun nameHeadings(headings: List<Heading>, body: Element) {
        val taken = body.select("[id]").mapTo(mutableSetOf()) { it.id() }
        val counts = mutableMapOf<String, Int>()
        for (heading in headings.filter { it.element.id().isEmpty() }) {
            step()
            val base = slugOf(heading.words).ifEmpty { "heading" }
            var count = counts[base] ?: 0
            var id = if (count == 0) base else "$base-$count"
            while (id in taken) id = "$base-${++count}"
            counts[base] = count + 1
            taken += id
            heading.element.id(id)
        }
    }

    /**
     * [body] in chapters, split at the top [headings] that come more than once, as a document's
     * sections' do, as nodes of the body or of the plain wrappers in it that hold headings, as an
     * exporter puts around a document, or each of its sections. A page with one such heading, or
     * none, is one chapter.
     */
    private fun partsOf(body: Element, headings: List<Heading>): List<List<Leaf>> {
        val leaves = mutableListOf<Leaf>()
        addLeaves(body, null, holdersOf(headings, ::step), leaves, ::step)
        val tag =
            SPLIT_AT.firstOrNull { tag -> leaves.count { it.node.isElement(tag) } > 1 }
                ?: return listOf(leaves)
        val parts = splitAt(tag, leaves)
        return if (parts.size > 1) parts else listOf(leaves)
    }

    /**
     * [leaves] split at each [tag] heading. A heading with nothing shown before the next, as a
     * document's title often is, starts the chapter after it, as does whatever shows nothing, such
     * as an anchor or the page's navigation; headings at the very end, with nothing after them, end
     * the last chapter.
     */
    private fun splitAt(tag: String, leaves: List<Leaf>): List<List<Leaf>> {
        val parts = mutableListOf<List<Leaf>>()
        var held = mutableListOf<Leaf>()
        var shows = false
        for (leaf in leaves) {
            step()
            if (shows && leaf.node.isElement(tag)) {
                parts += held
                held = mutableListOf()
                shows = false
            }
            held += leaf
            shows = shows || leaf.node.showsBesidesHeadings()
        }
        if (shows || parts.isEmpty()) parts += held
        else parts[parts.lastIndex] = parts.last() + held
        return parts
    }

    /**
     * Points each link to a place in the document at that place in its chapter, whether the link
     * gives its id as it was or %-escaped. One to a place there isn't leads nowhere, so it's left
     * as what's in it ([deadLinkName]).
     */
    private fun relink(
        body: Element,
        renamed: Map<String, String>,
        targets: Map<String, Int>,
        names: List<String>,
    ) {
        for (link in body.select("a[href^=#]")) {
            step()
            val given = link.attr("href").drop(1)
            val id =
                listOf(given, percentDecoded(given)).firstNotNullOfOrNull {
                    renamed[it] ?: it.takeIf(targets::containsKey)
                }
            val chapter = id?.let(targets::get)
            if (id != null && chapter != null) {
                link.attr("href", "${names[chapter]}#${fragmentOf(id)}")
            } else {
                link.tagName(link.deadLinkName()).removeAttr("href")
            }
        }
    }

    /**
     * [part] as its chapter's XHTML, put into [body] in copies of its wrappers, or as its words if
     * it won't make XML however it's written.
     */
    private fun xhtmlOf(part: List<Leaf>, body: Element, attributes: String, head: String): String {
        fill(body, part)
        // Written and read as it goes, a big chapter's every few thousand characters.
        val written = BoundedText(Int.MAX_VALUE, ::tick).also { body.html(it) }
        val xhtml = Xhtml.withoutRefused(written.toString(), ::tick)
        return if (Xhtml.isWellFormed(PageParts(head, attributes, xhtml), ::tick)) xhtml
        else "<p>${escape(body.text().trim())}</p>"
    }

    /**
     * Puts [part] in [body], each node in shallow copies of the wrappers it was in, shared with the
     * nodes next to it that were in them too, so each copy holds what its wrapper did of the part.
     * Once the copies come to [MAX_WRAPPER_CHARS], as wrappers with long attributes, or deep in
     * each other, around many sections would, no more are made, and what's left goes in those
     * already open, or straight in the chapter.
     */
    private fun fill(body: Element, part: List<Leaf>) {
        body.empty()
        // The wrappers open, outermost first, with their copies.
        val open = mutableListOf<Pair<Wrapper, Element>>()
        for (leaf in part) {
            // The wrappers to open, innermost first, out to one that's open already, if any.
            val opening = mutableListOf<Wrapper>()
            var wrapper = leaf.wrapper
            while (wrapper != null && open.getOrNull(wrapper.depth)?.first !== wrapper) {
                opening += wrapper
                wrapper = wrapper.outer
            }
            while (open.size > (wrapper?.depth ?: -1) + 1) open.removeAt(open.lastIndex)
            for (opened in opening.asReversed()) {
                if (wrapped > MAX_WRAPPER_CHARS) break
                val copy = opened.element.shallowClone()
                wrapped += copy.outerHtml().length
                (open.lastOrNull()?.second ?: body).appendChild(copy)
                open += opened to copy
            }
            (open.lastOrNull()?.second ?: body).appendChild(leaf.node)
        }
    }

    /**
     * The contents: the document's headings to the third level, each under the one before it of a
     * higher level, each pointing at its chapter if it's the first thing there, else at itself; or
     * the document's [title], if it has none.
     */
    private fun contentsOf(
        parts: List<List<Leaf>>,
        inParts: List<List<Heading>>,
        names: List<String>,
        title: String,
    ): List<ContentsLine> {
        val lines = inParts.flatMapIndexed { i, headings ->
            val first = parts[i].firstOrNull { !it.node.isBlankText() }?.node
            headings
                .filter { it.level <= CONTENTS_LEVELS && it.words.isNotBlank() }
                .map { heading ->
                    val href =
                        if (heading.element === first) names[i]
                        else "${names[i]}#${fragmentOf(heading.element.id())}"
                    Branch(heading.level, heading.words, href)
                }
        }
        if (lines.isEmpty()) return listOf(ContentsLine(title, names.first()))
        val top = mutableListOf<Branch>()
        val open = ArrayDeque<Branch>()
        for (line in lines) {
            while (open.isNotEmpty() && open.last().level >= line.level) open.removeLast()
            (open.lastOrNull()?.under ?: top) += line
            open += line
        }
        return top.map { it.line() }
    }

    private companion object {
        /** How far writing a document up has got once its body is copied. */
        const val COPIED = 1 / 3f

        /**
         * How many characters of copies of wrappers the chapters can have between them, about a
         * megabyte: more than an exporter's wrappers come to, but not a long attribute's copies in
         * each of hundreds of sections.
         */
        const val MAX_WRAPPER_CHARS = 1_000_000
    }
}

/**
 * Makes each id in a body one XHTML can have, on one element there, as it visits each element: an
 * empty one goes, spaces become hyphens, and of those alike the first keeps it and the others are
 * numbered after it, past the ids the body has, each id's numbers carrying on from where they got
 * to. What points at one of a drawing's own ids that changed, in the drawing, points at it still,
 * as each drawing's references are to its own parts. Tells [tick] every [REPORT_EVERY] elements.
 */
private class UniqueIds(private val given: Set<String>, private val tick: () -> Unit) :
    NodeVisitor {
    private val taken = mutableSetOf<String>()

    /** The number the next element with each id, made one XHTML can have, would try. */
    private val next = mutableMapOf<String, Int>()
    private var visited = 0

    /** What each id a link could give is now: what the first element with it has. */
    val now = mutableMapOf<String, String>()

    /** The outermost drawing being visited, and what each of its own ids first became. */
    private var drawing: Element? = null
    private val inDrawing = mutableMapOf<String, String>()

    override fun head(node: Node, depth: Int) {
        if (node !is Element) return
        if (++visited % REPORT_EVERY == 0) tick()
        if (drawing == null && node.normalName() == "svg") drawing = node
        if (node.hasAttr("id")) rename(node)
    }

    override fun tail(node: Node, depth: Int) {
        if (node === drawing) {
            repoint(node, inDrawing.filter { it.key != it.value })
            drawing = null
            inDrawing.clear()
        }
    }

    private fun rename(element: Element) {
        val old = element.id()
        val good = idOf(old)
        if (good.isEmpty()) {
            element.removeAttr("id")
        } else {
            var id = good
            if (id in taken) {
                var count = next[good] ?: 0
                do id = "$good-${++count}" while (id in taken || id in given)
                next[good] = count
            }
            taken += id
            element.id(id)
            now.putIfAbsent(old, id)
            if (drawing != null) inDrawing.putIfAbsent(old, id)
        }
    }

    companion object {
        /**
         * Makes [body]'s ids unique, telling [tick] as it goes, returning what each id a link could
         * give is now.
         */
        fun of(body: Element, tick: () -> Unit): Map<String, String> {
            val given = body.getElementsByAttribute("id").mapTo(mutableSetOf()) { idOf(it.id()) }
            val ids = UniqueIds(given, tick)
            body.traverse(ids)
            return ids.now
        }
    }
}

/** A heading of the document, with how deep it is and its words, read once and cut if long. */
private class Heading(val element: Element) {
    val level = element.normalName()[1].digitToInt()
    val words = cut(element.text().trim())
}

/**
 * A plain wrapper in the body, around a document or its sections, in the wrapper [outer], if any.
 */
private class Wrapper(val element: Element, val outer: Wrapper?) {
    /** How many wrappers it's in. */
    val depth: Int = (outer?.depth ?: -1) + 1
}

/** A node of the body that a chapter takes whole, in the innermost [wrapper] it's in, if any. */
private class Leaf(val node: Node, val wrapper: Wrapper?)

/** A line of the contents, with the lines under it, as the contents are being put together. */
private class Branch(val level: Int, val title: String, val href: String) {
    val under = mutableListOf<Branch>()

    fun line(): ContentsLine = ContentsLine(title, href, under.map { it.line() })
}

/**
 * A document's title: [given], as its `<title>` or its front matter gives it, or else the words of
 * [page]'s first top heading, as its book's contents have them, each cut short if it's long; null
 * if it has neither. The library reads a document's title this way too, from its start.
 */
internal fun titleOf(given: String?, page: Document): String? {
    val title = cut(given?.trim().orEmpty())
    if (title.isNotEmpty()) return title
    return firstTopHeadingIn(page.body())?.let { cut(it.text().trim()) }?.ifEmpty { null }
}

/**
 * [body]'s first top heading as its book has it: not one inside another heading, which isn't one,
 * or in what goes with everything in it as it's copied ([BodyCopy]), such as a template.
 */
private fun firstTopHeadingIn(body: Element): Element? {
    var first: Element? = null
    NodeTraversor.filter(
        { node, _ ->
            when {
                node !is Element -> NodeFilter.FilterResult.CONTINUE
                (Markup.of(node.tag().namespace()) ?: Markup.HTML).drops(
                    node.tagName().substringAfterLast(':')
                ) -> NodeFilter.FilterResult.SKIP_ENTIRELY
                node.normalName() == "h1" -> {
                    first = node
                    NodeFilter.FilterResult.STOP
                }
                node.isHeading() -> NodeFilter.FilterResult.SKIP_ENTIRELY
                else -> NodeFilter.FilterResult.CONTINUE
            }
        },
        body,
    )
    return first
}

/** [body]'s headings, but not one inside another, which isn't one, in order. */
private fun headingsIn(body: Element, step: () -> Unit): List<Heading> {
    val headings = mutableListOf<Heading>()
    NodeTraversor.filter(
        { node, _ ->
            step()
            if (node.isHeading()) {
                headings += Heading(node as Element)
                NodeFilter.FilterResult.SKIP_CHILDREN
            } else {
                NodeFilter.FilterResult.CONTINUE
            }
        },
        body,
    )
    return headings
}

/** The headings in [part], in order, as [headings] has them for their elements. */
private fun headingsIn(
    part: List<Leaf>,
    headings: Map<Element, Heading>,
    step: () -> Unit,
): List<Heading> {
    val found = mutableListOf<Heading>()
    for (leaf in part) {
        NodeTraversor.filter(
            { node, _ ->
                step()
                val heading = headings[node]?.also { found += it }
                if (heading != null) NodeFilter.FilterResult.SKIP_CHILDREN
                else NodeFilter.FilterResult.CONTINUE
            },
            leaf.node,
        )
    }
    return found
}

/** The elements that hold a heading a document can be split at. */
private fun holdersOf(headings: List<Heading>, step: () -> Unit): Set<Element> {
    val holders = mutableSetOf<Element>()
    for (heading in headings.filter { it.element.normalName() in SPLIT_AT }) {
        step()
        var parent = heading.element.parent()
        while (parent != null && holders.add(parent)) parent = parent.parent()
    }
    return holders
}

/**
 * Adds [element]'s nodes to [leaves], in [wrapper], opening those of the plain wrappers in it that
 * hold headings ([holders]), as an exporter puts around a document or its sections.
 */
private fun addLeaves(
    element: Element,
    wrapper: Wrapper?,
    holders: Set<Element>,
    leaves: MutableList<Leaf>,
    step: () -> Unit,
) {
    for (node in element.childNodes()) {
        step()
        if (node is Element && node in holders && node.normalName() in WRAPPERS) {
            addLeaves(node, Wrapper(node, wrapper), holders, leaves, step)
        } else {
            leaves += Leaf(node, wrapper)
        }
    }
}

/** Which chapter each id is in: the first it's in, as a wrapper's copies are in several. */
private fun targetsOf(parts: List<List<Leaf>>, step: () -> Unit): Map<String, Int> {
    val targets = mutableMapOf<String, Int>()
    val seen = mutableSetOf<Wrapper>()
    for ((i, part) in parts.withIndex()) {
        for (leaf in part) {
            step()
            idsAt(leaf, seen).forEach { targets.putIfAbsent(it, i) }
        }
    }
    return targets
}

/** The ids in [leaf], and on the wrappers it's in that haven't been [seen] yet. */
private fun idsAt(leaf: Leaf, seen: MutableSet<Wrapper>): List<String> {
    val ids = mutableListOf<String>()
    var wrapper = leaf.wrapper
    while (wrapper != null && seen.add(wrapper)) {
        if (wrapper.element.hasAttr("id")) ids += wrapper.element.id()
        wrapper = wrapper.outer
    }
    (leaf.node as? Element)?.getElementsByAttribute("id")?.mapTo(ids) { it.id() }
    return ids
}

/**
 * [page]'s direction: its body's, or else its root's, the first a browser reads as one
 * ([directionOf]).
 */
private fun directionIn(page: Document): String? =
    listOfNotNull(page.body().attr("dir"), page.selectFirst("html")?.attr("dir"))
        .firstNotNullOfOrNull(::directionOf)

/**
 * What every chapter's body says of [page]'s [direction] and language: its body's own language, as
 * Word says it there, if it's written as a language tag ([languageTagOf]). Its root's language is
 * the book's already.
 */
private fun bodyAttributesOf(page: Document, direction: String?): String =
    listOfNotNull(
            direction?.let { "dir=\"$it\"" },
            languageTagOf(page.body().attr("lang"))?.let { "lang=\"$it\"" },
        )
        .joinToString(" ")

/**
 * Points [drawing]'s parts that point at one of its own ids that [changed], by `#` or `url(#`, at
 * what it is now.
 */
private fun repoint(drawing: Element, changed: Map<String, String>) {
    if (changed.isEmpty()) return
    for (part in drawing.allElements) {
        for (attribute in part.attributes()) {
            val value = attribute.value
            val now =
                if (value.startsWith("#")) {
                    changed[value.drop(1)]?.let { "#$it" } ?: value
                } else {
                    LOCAL_URL.replaceIn(value) { match ->
                        changed[match[2]]?.let { "url(#$it)" } ?: match.value
                    }
                }
            if (now != value) attribute.setValue(now)
        }
    }
}

/**
 * What a link that leads nowhere becomes: a span, or a div if it holds blocks, as a heading. It
 * isn't left a link, as Readium takes a tap on any `<a>` for a link's, so it wouldn't turn the
 * page.
 */
internal fun Element.deadLinkName(): String =
    if (selectFirst(BLOCK_ELEMENTS) != null) "div" else "span"

/** Whether this is a [tag] element. */
private fun Node.isElement(tag: String): Boolean = this is Element && normalName() == tag

/** Whether this is a heading, of any level. */
private fun Node.isHeading(): Boolean = this is Element && normalName() in HEADING_TAGS

/** Whether this is blank text, which shows nothing. */
private fun Node.isBlankText(): Boolean = this is TextNode && isBlank

/**
 * Whether this node shows something besides headings: words, or a picture, a drawing, an equation
 * or a table. An empty anchor, a line break or the page's navigation shows nothing of its own.
 */
private fun Node.showsBesidesHeadings(): Boolean =
    when (this) {
        is TextNode -> !isBlank
        is Element ->
            !isHeading() &&
                normalName() != "nav" &&
                (hasText() || `is`(SHOWN) || selectFirst(SHOWN) != null)
        else -> false
    }

/** [id] as an id in XHTML: with no spaces, at either end or in it, where it has hyphens. */
private fun idOf(id: String): String = id.trim().replace(SPACES, "-")

/**
 * A heading's id as GitHub makes it from its [words], so links written for GitHub find it: in lower
 * case, its letters, marks, numbers, joining punctuation, as `_` is, and hyphens kept, each space a
 * hyphen, and the rest left out; cut short as long words are.
 */
private fun slugOf(words: String): String {
    val slug = StringBuilder()
    words.lowercase().codePoints().forEach { code ->
        if (code == ' '.code) slug.append('-')
        else if (code == '-'.code || Character.getType(code) in SLUGGED) slug.appendCodePoint(code)
    }
    return slug.toString().upTo(MAX_WORDS)
}

/**
 * [id] as a URL's fragment: what a fragment can't hold as it is, as `%`, `#`, spaces and letters
 * past ASCII, %-escaped as UTF-8.
 */
private fun fragmentOf(id: String): String = buildString {
    for (byte in id.toByteArray()) {
        val code = byte.toUByte().toInt()
        if (code.toChar() in IN_FRAGMENT) append(code.toChar())
        else append("%%%02X".format(Locale.ROOT, code))
    }
}

/**
 * [words] cut at a word to [MAX_WORDS] characters or so, with "…" after them, if they're longer.
 */
private fun cut(words: String): String {
    if (words.length <= MAX_WORDS) return words
    val space = words.lastIndexOf(' ', MAX_WORDS)
    val cut = if (space > 0) words.substring(0, space) else words.upTo(MAX_WORDS)
    return cut.trimEnd() + "…"
}

/** The first [most] characters of this, not splitting a character written as two. */
private fun String.upTo(most: Int): String =
    if (length <= most) this
    else substring(0, if (this[most - 1].isHighSurrogate()) most - 1 else most)

/** How long a title, a contents line or a heading's id can be, in characters, or about. */
private const val MAX_WORDS = 200

private const val UNKNOWN_LANGUAGE = "und"

private val HEADING_TAGS = setOf("h1", "h2", "h3", "h4", "h5", "h6")

/** The headings the contents list, by level. */
private const val CONTENTS_LEVELS = 3

/** The headings a document can be split into chapters at, the top level first. */
private val SPLIT_AT = listOf("h1", "h2", "h3")

/** The plain wrappers a document, or each of its sections, can be in. */
private val WRAPPERS = setOf("div", "section", "article", "main", "header")

/** What shows in a chapter without words. */
private const val SHOWN = "img, svg, math, table"

/** What a link that leads nowhere becomes a div for holding, rather than a span. */
private const val BLOCKS =
    "address, article, aside, blockquote, details, dd, div, dl, dt, figcaption, figure, footer, " +
        "h1, h2, h3, h4, h5, h6, header, hgroup, hr, li, main, menu, nav, ol, p, pre, section, " +
        "summary, table, ul"

/** [BLOCKS] parsed once, as a page can have thousands of links that lead nowhere. */
private val BLOCK_ELEMENTS: Evaluator = QueryParser.parse(BLOCKS)

private val SPACES = Regex("\\s+")

/**
 * A `url()` pointing at a place in a drawing, by its id, which can't hold a bracket: so a run of
 * `url(#` with no end, each tried in turn, is read no further than the next.
 */
private val LOCAL_URL = Regex("""url\(\s*(['"]?)#([^'"()\s]+)\1\s*\)""")

/** The kinds of characters GitHub keeps in a heading's id. */
private val SLUGGED =
    setOf(
            Character.UPPERCASE_LETTER,
            Character.LOWERCASE_LETTER,
            Character.TITLECASE_LETTER,
            Character.MODIFIER_LETTER,
            Character.OTHER_LETTER,
            Character.NON_SPACING_MARK,
            Character.ENCLOSING_MARK,
            Character.COMBINING_SPACING_MARK,
            Character.DECIMAL_DIGIT_NUMBER,
            Character.LETTER_NUMBER,
            Character.OTHER_NUMBER,
            Character.CONNECTOR_PUNCTUATION,
        )
        .mapTo(mutableSetOf()) { it.toInt() }

/**
 * What a URL's fragment holds as it is: ASCII's letters and digits, and the marks RFC 3986 lets it.
 */
private const val IN_FRAGMENT =
    """ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~!$&'()*+,;=:@/?"""

/**
 * Kendai's few styles for what documents hold and books rarely do: links in the seal's colour, as
 * the light themes would have them, where Readium colours links only while it overrides a book's
 * colours (dark pages and e-ink), a touch darker so they keep 4.5:1 on Sepia's page as on Paper's;
 * tables and code; an old page's centred blocks; and a task's box, a tick drawn in it if it's done,
 * each a line the page's colour, in place of its item's bullet.
 */
private const val DOCUMENT_STYLE =
    """a { color: #a43d29; }
table { border-collapse: collapse; margin: 1em 0; }
th, td { border: 1px solid currentColor; padding: 0.25em 0.5em; text-align: start; }
pre { white-space: pre-wrap; overflow-wrap: anywhere; }
code, pre { font-family: monospace; }
blockquote { margin: 1em 1.5em; }
.$CENTRED { text-align: center; }
.$TASK {
  display: inline-block; position: relative; box-sizing: border-box; vertical-align: -0.1em;
  width: 0.85em; height: 0.85em; border: 0.09em solid currentColor; border-radius: 0.15em;
}
.$TASK_DONE::after {
  content: ""; position: absolute; left: 0.2em; top: 0.03em; width: 0.2em; height: 0.4em;
  border: solid currentColor; border-width: 0 0.09em 0.09em 0; transform: rotate(45deg);
}
.$TASK_ITEM { list-style-type: none; }
"""
