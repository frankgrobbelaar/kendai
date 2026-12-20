package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.Exth
import io.github.frankgrobbelaar.kendai.library.KindleFile
import io.github.frankgrobbelaar.kendai.library.KindleHeaders
import java.io.IOException
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Entities
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

/**
 * Writes an older MOBI book up as web pages. Its text is one long page of Mobipocket's HTML: page
 * breaks divide it into chapters, a link says which byte of the text it points at (`filepos`) and a
 * picture which record it's in (`recindex`). An anchor goes into the text at each byte a link or
 * the contents point at; then jsoup reads it as a browser would, and each chapter is written out as
 * XHTML.
 */
internal class MobiConverter(
    private val kindle: KindleFile,
    private val part: KindleHeaders,
    private val fallbackTitle: String,
) {
    private val resources = KindleResources(kindle, kindle.firstResourceOf(part))

    fun read(progress: (Float) -> Unit = {}): WebBook {
        val raw = KindleText.read(kindle, part, progress)
        val ncx = contentsIndex()
        val targets =
            (buildList {
                    // The text's been read, so the pass tells that, where Cancel can stop it.
                    FILEPOS.forEachIn(String(raw, Charsets.ISO_8859_1), tick = { progress(1f) }) {
                        it[1].toIntOrNull()?.let(::add)
                    }
                } + ncx?.entries.orEmpty().mapNotNull { it.value(OFFSET) })
                .toSortedSet()
        val html = String(withAnchors(raw, targets), part.encoding)
        val tocAt = GUIDE_TOC.find(html)?.groupValues?.get(1)?.toIntOrNull()
        val document = Jsoup.parse(forParsing(GUIDE.replace(html, "")))
        val parts = partsOf(document.body().childNodes().toList().flatMap(::spread))
        val chapterOf = mutableMapOf<String, Int>()
        parts.forEachIndexed { i, nodes ->
            nodes.filterIsInstance<Element>().forEach { node ->
                node.getElementsByAttribute("id").forEach { chapterOf.putIfAbsent(it.id(), i) }
                node
                    .getElementsByTag("a")
                    .filter { it.hasAttr("name") }
                    .forEach { chapterOf.putIfAbsent(it.attr("name"), i) }
            }
        }
        val bodies = parts.map { nodes -> bodyOf(nodes, chapterOf) }
        val hrefOf = { offset: Int ->
            chapterOf["$ANCHOR$offset"]?.let { chapterName(it) + "#$ANCHOR$offset" }
        }
        val titles = ncx?.let { titlesOf(it, chapterOf) }.orEmpty()
        val chapters = bodies.mapIndexed { i, body ->
            val xhtml = body.html()
            Chapter(chapterName(i), titles[i] ?: headingOf(xhtml) ?: (i + 1).toString(), xhtml)
        }
        val contents =
            ncx?.let { index -> contentsOf(index) { entry -> entry.value(OFFSET)?.let(hrefOf) } }
                ?.ifEmpty { null }
                ?: tocAt?.let { at -> chapterOf["$ANCHOR$at"]?.let { tocPage(bodies[it]) } }
        val cover = part.exth.number(Exth.COVER)?.let(resources::offset)
        val shown = cover != null && chapters.firstOrNull()?.body?.contains(cover.name) == true
        return WebBook(
            details = kindleDetailsOf(part, fallbackTitle, raw),
            chapters = chapters,
            resources = resources.all,
            contents = contents.orEmpty(),
            cover = cover,
            coverPage = cover != null && !shown,
        )
    }

    /** The book's index of its contents, or null if it has none or it can't be read. */
    private fun contentsIndex(): KindleIndex? =
        try {
            part.ncx?.let { KindleIndex.read(kindle, it, part.encoding) }
        } catch (_: IOException) {
            // The contents are a help, not the book: it's converted without them.
            null
        }

    /** The title of each chapter that a line of the contents points into, by chapter. */
    private fun titlesOf(index: KindleIndex, chapterOf: Map<String, Int>): Map<Int, String> {
        val titles = mutableMapOf<Int, String>()
        for (entry in index.entries) {
            val chapter = entry.value(OFFSET)?.let { chapterOf["$ANCHOR$it"] } ?: continue
            val title = index.string(entry.value(LABEL))?.trim()
            if (!title.isNullOrEmpty()) titles.putIfAbsent(chapter, title)
        }
        return titles
    }

    /**
     * The contents a book's own contents page gives, from its links, or null if it doesn't have
     * enough to be one.
     */
    private fun tocPage(body: Element): List<ContentsLine>? =
        body
            .select("a[href^=chapter-]")
            .map { ContentsLine(it.text().trim(), it.attr("href")) }
            .filter { it.title.isNotEmpty() }
            .takeIf { it.size >= MIN_TOC_LINES }

    /**
     * [raw] with an empty anchor at each of the [targets], so links can point at it. An anchor that
     * would land inside a tag goes just before it.
     */
    private fun withAnchors(raw: ByteArray, targets: Set<Int>): ByteArray {
        val out = Bytes(raw.size + targets.size * ANCHOR_SIZE)
        var copied = 0
        for (target in targets) {
            if (target !in 0..raw.size) continue
            val at = outsideTag(raw, target).coerceAtLeast(copied)
            out.add(raw.copyOfRange(copied, at))
            out.add("<a id=\"$ANCHOR$target\"></a>".toByteArray())
            copied = at
        }
        out.add(raw.copyOfRange(copied, raw.size))
        return out.toByteArray()
    }

    /**
     * Mobipocket's markup as jsoup has to see it: every page break written as an empty element,
     * however the book wrote it, as an open one would take the rest of the book inside it.
     */
    private fun forParsing(html: String): String =
        Xhtml.asHtml(
            PAGE_BREAK_TAG.replaceIn(html) {
                if (it.value.startsWith("</")) "" else "<$PAGE_BREAK></$PAGE_BREAK>"
            }
        )

    /** [at], or the start of the tag it's inside. */
    private fun outsideTag(raw: ByteArray, at: Int): Int {
        val last =
            (at - 1 downTo maxOf(0, at - MAX_TAG)).firstOrNull { raw[it] == LT || raw[it] == GT }
        return if (last != null && raw[last] == LT) last else at
    }

    /**
     * [node] in pieces chapters can be made of. An element that holds a page break, or more text
     * than a chapter does, as when a `div`, an unclosed `font` or one of Mobipocket's own elements
     * wraps the whole book, is cut into copies of itself: at each page break, which comes out from
     * inside it, and once a copy holds enough text. Only the first copy keeps the element's id.
     */
    private fun spread(node: Node): List<Node> {
        val divides =
            node is Element &&
                !node.isPageBreak() &&
                (node.getElementsByTag(PAGE_BREAK).isNotEmpty() ||
                    textLengthOf(node) > SPLIT_LENGTH)
        if (!divides) return listOf(node)
        val pieces = mutableListOf<Node>()
        var copy: Element? = null
        var copies = 0
        var length = 0
        for (child in node.childNodes().toList().flatMap(::spread)) {
            if (child.isPageBreak()) {
                pieces += child
                copy = null
                continue
            }
            val size = textLengthOf(child)
            if (copy == null || length >= SPLIT_LENGTH) {
                copy = node.shallowClone()
                if (copies++ > 0) copy.removeAttr("id")
                // Added, not +=: an element is also the elements in it.
                pieces.add(copy)
                length = 0
            }
            copy.appendChild(child)
            length += size
        }
        return pieces
    }

    private fun Node.isPageBreak(): Boolean = this is Element && normalName() == PAGE_BREAK

    /**
     * [nodes] divided into chapters: at each page break, and once a chapter holds [SPLIT_LENGTH]
     * characters, so none is too long to page through quickly. What shows nothing goes with the
     * chapter after it, so the anchors in it go somewhere.
     */
    private fun partsOf(nodes: List<Node>): List<List<Node>> {
        val parts = mutableListOf<List<Node>>()
        var current = mutableListOf<Node>()
        var length = 0
        for (node in nodes) {
            val pageBreak = node.isPageBreak()
            if (!pageBreak) {
                current += node
                length += textLengthOf(node)
            }
            if ((pageBreak || length >= SPLIT_LENGTH) && current.any(::shows)) {
                parts += current
                current = mutableListOf()
                length = 0
            }
        }
        when {
            current.any(::shows) || parts.isEmpty() -> parts += current
            else -> parts[parts.lastIndex] = parts.last() + current
        }
        return parts
    }

    private fun textLengthOf(node: Node): Int =
        when (node) {
            is TextNode -> node.text().length
            is Element -> node.text().length
            else -> 0
        }

    private fun shows(node: Node): Boolean =
        when (node) {
            is TextNode -> !node.isBlank
            // The node itself or one inside it: from jsoup 1.25, select leaves out the node itself.
            is Element -> node.hasText() || node.`is`(SHOWN) || node.selectFirst(SHOWN) != null
            else -> false
        }

    /** A chapter's body: [nodes] with Mobipocket's ways made the web's, ready to write as XHTML. */
    private fun bodyOf(nodes: List<Node>, chapterOf: Map<String, Int>): Element {
        val page = Document.createShell("")
        page
            .outputSettings()
            .syntax(Document.OutputSettings.Syntax.xml)
            .escapeMode(Entities.EscapeMode.xhtml)
            .charset(Charsets.UTF_8)
            .prettyPrint(false)
        val body = page.body()
        nodes.forEach(body::appendChild)
        body.getElementsByTag(PAGE_BREAK).remove()
        for (link in body.select("a[filepos]")) {
            val target = link.attr("filepos").trim().toIntOrNull()?.let { "$ANCHOR$it" }
            val chapter = target?.let(chapterOf::get)
            link.removeAttr("filepos")
            if (chapter != null) link.attr("href", "${chapterName(chapter)}#$target")
        }
        for (link in body.select("a[href^=#]")) {
            chapterOf[link.attr("href").removePrefix("#")]?.let {
                link.attr("href", chapterName(it) + link.attr("href"))
            }
        }
        body.select("a[name]:not([id])").forEach { it.id(it.attr("name")) }
        pictures(body)
        for (element in body.getAllElements().toList()) tidy(element)
        return body
    }

    /** Each picture shows the record its `recindex` names, or goes if there's none. */
    private fun pictures(body: Element) {
        for (picture in body.getElementsByTag("img")) {
            val number = RECORD_ATTRIBUTES.firstNotNullOfOrNull {
                picture.attr(it).trim().toIntOrNull()
            }
            val resource = number?.let(resources::numbered)
            when {
                resource != null -> picture.attr("src", resource.name)
                !picture.hasAttr("src") -> picture.remove()
            }
            RECORD_ATTRIBUTES.forEach(picture::removeAttr)
        }
    }

    /**
     * [element] as XHTML can hold it: Mobipocket's own tags give way to what they hold, attributes
     * with prefixes nobody declared go, and a paragraph's height and width, its space above and its
     * indent, become styles.
     */
    private fun tidy(element: Element) {
        if (element.parent() == null) return
        if (':' in element.tagName()) {
            element.unwrap()
            return
        }
        for (attribute in element.attributes().asList()) {
            val key = attribute.key
            if ((':' in key && !key.startsWith("xml:")) || key == "xmlns") element.removeAttr(key)
        }
        val styles =
            listOf("height" to "margin-top", "width" to "text-indent").mapNotNull {
                (attribute, property) ->
                element
                    .attr(attribute)
                    .trim()
                    .takeIf { element.normalName() in BLOCKS && LENGTH.matches(it) }
                    ?.let { "$property: $it" }
            }
        if (styles.isNotEmpty()) {
            element.removeAttr("height").removeAttr("width")
            val own = element.attr("style").trim().removeSuffix(";")
            element.attr(
                "style",
                (listOf(own).filter { it.isNotEmpty() } + styles).joinToString("; "),
            )
        }
    }

    private companion object {
        const val ANCHOR = "filepos"
        const val ANCHOR_SIZE = 32
        const val OFFSET = 1
        const val LABEL = 3
        const val PAGE_BREAK = "mbp:pagebreak"
        const val SHOWN = "img, hr, svg, table"
        const val MAX_TAG = 4096
        const val MIN_TOC_LINES = 2
        const val LT = '<'.code.toByte()
        const val GT = '>'.code.toByte()

        /**
         * How much text, in characters, a chapter can hold before it's divided: some 40 pages on a
         * phone, as for FB2. Changing it moves places in converted books.
         */
        const val SPLIT_LENGTH = 100_000
        val FILEPOS = Regex("""filepos\s*=\s*["']?0*(\d{1,10})""", RegexOption.IGNORE_CASE)
        // Tags are read only up to the next one, and the guide only up to a tag of its own name
        // ([inside]), so a damaged book's text never has to be read again from each of many
        // starts.
        val PAGE_BREAK_TAG = Regex("""</?mbp:pagebreak\b[^<>]*>""", RegexOption.IGNORE_CASE)
        val GUIDE = Regex("<guide\\b${inside("guide")}</guide>", RegexOption.IGNORE_CASE)
        val GUIDE_TOC =
            Regex(
                """<reference\b[^<>]*type\s*=\s*["']?toc["']?[^<>]*filepos\s*=\s*["']?0*(\d{1,10})""",
                RegexOption.IGNORE_CASE,
            )
        val RECORD_ATTRIBUTES = listOf("recindex", "hirecindex", "lorecindex")
        val BLOCKS = setOf("p", "div", "blockquote", "li", "h1", "h2", "h3", "h4", "h5", "h6")
        val LENGTH = Regex("""-?\d+(\.\d+)?(em|ex|pt|px|%)""")
    }
}
