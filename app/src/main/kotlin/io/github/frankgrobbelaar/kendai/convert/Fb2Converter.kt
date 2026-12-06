package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.bookXmlParser
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import org.jsoup.nodes.Entities
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException

/**
 * Writes an FB2 book up as web pages. FB2 is XML: its description gives the details, the main
 * body's sections become chapters, a body of notes becomes a chapter of its own, and its Base64
 * binaries become the pictures.
 */
internal object Fb2Converter {
    /**
     * Reads [file], telling [progress] how far it got, from 0 to 1. Throws an IOException if it
     * isn't an FB2 book.
     */
    fun read(file: File, progress: (Float) -> Unit = {}): WebBook {
        val length = file.length().coerceAtLeast(1)
        val fiction =
            try {
                file.inputStream().buffered().use { input ->
                    Fb2Parser(CountingStream(input) { progress(PARSING * it / length) }).parse()
                }
            } catch (e: XmlPullParserException) {
                throw IOException("${file.name} isn't an FB2 book", e)
            }
        return Fb2Writer(fiction, identifierOf(fiction, file)) {
                progress(PARSING + (1 - PARSING) * it)
            }
            .write()
    }

    /** The book's own id, else one made from its file's bytes, so the same book keeps one. */
    private fun identifierOf(fiction: Fiction, file: File): String {
        val own = fiction.description?.find("document-info")?.find("id")?.text()
        if (!own.isNullOrBlank()) return own
        val digest = MessageDigest.getInstance("SHA-1")
        file.inputStream().use { input ->
            val buffer = ByteArray(BUFFER)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return "urn:uuid:${UUID.nameUUIDFromBytes(digest.digest())}"
    }

    /** How much of the work reading the XML is; writing the chapters is the rest. */
    private const val PARSING = 0.7f
    private const val BUFFER = 64 * 1024
}

/** An element of the book, with its text and elements in order. */
private class Element(val name: String, val attributes: MutableMap<String, String>) {
    /** Its text and elements, in order. */
    val children = mutableListOf<Any>()

    val elements: List<Element>
        get() = children.filterIsInstance<Element>()

    fun find(name: String): Element? = elements.find { it.name == name }

    fun findAll(name: String): List<Element> = elements.filter { it.name == name }

    /** Its text and its elements' text, with runs of white space as one space. */
    fun text(): String {
        val text = StringBuilder()
        fun walk(node: Any) {
            if (node is String) text.append(node)
            if (node is Element) {
                node.children.forEach(::walk)
                // A title's lines, run together, still read as words.
                if (node.name in LINES) text.append(' ')
            }
        }
        walk(this)
        return text.toString().replace(SPACES, " ").trim()
    }

    /** A link's target, whatever its namespace prefix: `l:href`, `xlink:href`. */
    val href: String?
        get() = attributes.entries.find { it.key.substringAfter(':') == "href" }?.value

    val id: String?
        get() = attributes["id"]?.let(::safe)
}

private val SPACES = Regex("\\s+")

/** Elements that are lines of their own, so the words either side of them don't run together. */
private val LINES = setOf("p", "v", "subtitle", "text-author", "date", "empty-line", "title")

/** A title's lines: each of its paragraphs, and any text between them. */
private fun titleLines(title: Element): List<List<Any>> {
    val lines = mutableListOf<List<Any>>()
    val loose = mutableListOf<Any>()
    fun endLine() {
        if (loose.hasContent()) lines += loose.toList()
        loose.clear()
    }
    for (child in title.children) {
        when {
            child is Element && child.name == "p" -> {
                endLine()
                lines += listOf(child)
            }
            child is Element && child.name == "empty-line" -> endLine()
            else -> loose += child
        }
    }
    endLine()
    return lines
}

/** Whether these elements and bits of text hold anything to read or show. */
private fun List<Any>.hasContent(): Boolean = any { it is Element || (it as String).isNotBlank() }

/**
 * An id or a name with nothing in it that would break a link or a file name: any other character
 * becomes its code, so ids that differ stay apart.
 */
private fun safe(name: String): String =
    buildString(name.length) {
        for (c in name) {
            if (c.isSafe()) append(c) else append('_').append(c.code.toString(HEX)).append('_')
        }
    }

private fun Char.isSafe(): Boolean = (code < ASCII_END && isLetterOrDigit()) || this in SAFE_MARKS

private const val SAFE_MARKS = "._-"
private const val ASCII_END = 128
private const val HEX = 16

/** A picture from the book's binaries. */
private class Binary(val mediaType: String, val bytes: ByteArray)

/** The parsed book: its description, its bodies, and its pictures by id. */
private class Fiction(
    val description: Element?,
    val bodies: List<Element>,
    val binaries: Map<String, Binary>,
)

/** Reads the XML into elements, decoding binaries as they come so their text isn't kept. */
private class Fb2Parser(input: InputStream) {
    private val parser = bookXmlParser(forgiving = true).apply { setInput(input, null) }
    private var description: Element? = null
    private val bodies = mutableListOf<Element>()
    private val binaries = mutableMapOf<String, Binary>()

    fun parse(): Fiction {
        val open = ArrayDeque<Element>()
        // Token by token, so a character's name that XML doesn't know can be looked up in HTML's.
        while (parser.nextToken() != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> start(open)
                XmlPullParser.TEXT,
                XmlPullParser.CDSECT -> open.lastOrNull()?.children?.add(parser.text)
                XmlPullParser.ENTITY_REF -> open.lastOrNull()?.children?.add(entity())
                XmlPullParser.END_TAG -> open.removeLastOrNull()
            }
        }
        if (bodies.isEmpty()) throw XmlPullParserException("There's no FB2 body")
        return Fiction(description, bodies, binaries)
    }

    /** An element starts: a binary is read whole, anything else opens inside the one open. */
    private fun start(open: ArrayDeque<Element>) {
        val name = parser.name.substringAfter(':')
        if (name == "binary") {
            binary()?.let { (id, binary) -> binaries[id] = binary }
            return
        }
        // Books nest a few levels deep; thousands of levels would only run kendai out of stack.
        if (open.size == MAX_DEPTH) throw XmlPullParserException("$name is nested too deep")
        val element = Element(name, attributes())
        open.lastOrNull()?.children?.add(element)
        open.addLast(element)
        if (open.size == 2 && name == "description") description = element
        if (open.size == 2 && name == "body") bodies += element
    }

    /** What an entity stands for: the text XML gives it, or HTML's character of that name. */
    private fun entity(): String {
        // Android's parser gives no text for an entity XML doesn't define, such as HTML's &nbsp;,
        // only its name. One that HTML doesn't know either stays as it was written.
        val name = parser.name.orEmpty()
        return parser.text ?: Entities.getByName(name).ifEmpty { "&$name;" }
    }

    private fun attributes(): MutableMap<String, String> =
        (0 until parser.attributeCount).associateTo(mutableMapOf()) {
            parser.getAttributeName(it) to parser.getAttributeValue(it)
        }

    /** A picture, unless the binary has no id, isn't valid Base64 or isn't a picture. */
    private fun binary(): Pair<String, Binary>? {
        val id = parser.getAttributeValue(null, "id")
        val text = parser.nextText()
        val bytes =
            try {
                // The decoder skips the line breaks and spaces Base64 is wrapped in.
                Base64.getMimeDecoder().decode(text)
            } catch (_: IllegalArgumentException) {
                return null
            }
        val type = pictureTypeOf(bytes)
        return if (id == null || type == null) null else id to Binary(type, bytes)
    }

    private companion object {
        const val MAX_DEPTH = 200
    }
}

/**
 * A chapter's worth of the book: its title, the heading level its titles start at, and its file's
 * name. A chapter of notes has a heading of its own.
 */
private class Part(val title: String, val level: Int, val notes: Boolean = false) {
    /** What it writes: elements, and any text between them. */
    val children = mutableListOf<Any>()
    var name = ""
}

/** Turns the parsed book into chapters, pictures, contents and details. */
private class Fb2Writer(
    private val fiction: Fiction,
    private val identifier: String,
    private val progress: (Float) -> Unit,
) {
    private val titleInfo = fiction.description?.find("title-info")
    private val bookTitle = titleInfo?.find("book-title")?.text().orEmpty().ifBlank { "Untitled" }

    /** The pictures by their ids, each with a file name made from its id. */
    private val pictures =
        fiction.binaries.entries
            .mapIndexed { i, (id, binary) ->
                val base = safe(id).substringBeforeLast('.')
                val name = "images/${i + 1}-$base.${extensionOf(binary.mediaType)}"
                id to Resource(name, binary.mediaType, binary.bytes)
            }
            .toMap()

    /** The chapter each id is in, so a link to it can name its file. */
    private val chapterOf = mutableMapOf<String, String>()

    /** The chapter each section that starts one starts. */
    private val startOf = mutableMapOf<Element, Part>()
    private var sectionsNamed = 0

    fun write(): WebBook {
        val main = fiction.bodies.find { it.attributes["name"] == null } ?: fiction.bodies.first()
        val parts = partsOf(main)
        for (notes in fiction.bodies.filter { it !== main }) {
            val title = notes.find("title")?.text().orEmpty().ifBlank { NOTES }
            parts += Part(title, level = 2, notes = true).apply { children += notes }
        }
        parts.forEachIndexed { i, part ->
            part.name = "chapter-${(i + 1).toString().padStart(CHAPTER_DIGITS, '0')}.xhtml"
        }
        for (part in parts) part.children.filterIsInstance<Element>().forEach { name(it, part) }
        val xhtml = Fb2Xhtml(pictures, chapterOf)
        val chapters = parts.mapIndexed { i, part ->
            progress(i.toFloat() / parts.size)
            Chapter(part.name, part.title, xhtml.chapter(part))
        }
        val cover = titleInfo?.find("coverpage")?.find("image")?.href?.removePrefix("#")
        return WebBook(
            details = details(),
            chapters = chapters,
            resources = pictures.values.toList(),
            contents = contentsOf(main, parts),
            cover = cover?.let(pictures::get),
        )
    }

    /**
     * The main body's chapters: what comes before its first section (the book's title, an epigraph)
     * as one, then one for each section. Anything between or after sections goes with the chapter
     * before it.
     */
    private fun partsOf(body: Element): MutableList<Part> {
        val parts = mutableListOf<Part>()
        val head = Part(bookTitle, level = 1)
        for (child in body.children) {
            when {
                child is Element && child.name == "section" -> addSection(child, 1, parts)
                parts.isEmpty() && child is String && child.isBlank() -> Unit
                else -> (parts.lastOrNull() ?: head.also(parts::add)).children += child
            }
        }
        return parts.ifEmpty { mutableListOf(head) }
    }

    /**
     * Adds [section], its title a heading of [level], as a chapter. A long one that holds sections
     * is split: what comes before its first section is one chapter, and each section is added in
     * turn, so no chapter is too long for the reader to page through quickly.
     */
    private fun addSection(section: Element, level: Int, parts: MutableList<Part>) {
        val title = section.find("title")?.text().orEmpty().ifBlank { bookTitle }
        if (section.findAll("section").isEmpty() || textLength(section) <= SPLIT_LENGTH) {
            parts += Part(title, level).apply { children += section }.also { startOf[section] = it }
            return
        }
        // The section's start keeps its attributes, and so its id and the link to it.
        val start = Element(section.name, section.attributes)
        parts += Part(title, level).apply { children += start }.also { startOf[section] = it }
        var started = false
        for (child in section.children) {
            when {
                child is Element && child.name == "section" -> {
                    started = true
                    addSection(child, level + 1, parts)
                }
                started -> parts.last().children += child
                else -> start.children += child
            }
        }
    }

    private fun textLength(element: Element): Int =
        element.children.sumOf { if (it is Element) textLength(it) else (it as String).length }

    /**
     * Notes which chapter each id is in, and gives an id to each titled section that hasn't one, so
     * the contents can point at it.
     */
    private fun name(element: Element, part: Part) {
        if (element.name == "section" && element.id == null && element.find("title") != null) {
            element.attributes["id"] = "kendai-section-${++sectionsNamed}"
        }
        element.id?.let { chapterOf[it] = part.name }
        element.elements.forEach { name(it, part) }
    }

    /**
     * The contents: the book's title for what comes before its sections, a line for each titled
     * section with its own sections under it, and the notes. An untitled section gives way to the
     * titled ones in it, or at the top, if it has none, to its number.
     */
    private fun contentsOf(main: Element, parts: List<Part>): List<ContentsLine> {
        val lines = mutableListOf<ContentsLine>()
        val first = parts.first()
        if (first.children.none { it is Element && it.name == "section" }) {
            lines += ContentsLine(bookTitle, first.name)
        }
        main.findAll("section").forEachIndexed { i, section ->
            lines += linesOf(section).ifEmpty { listOf(ContentsLine("${i + 1}", hrefOf(section))) }
        }
        parts.filter { it.notes }.mapTo(lines) { ContentsLine(it.title, it.name) }
        return lines
    }

    private fun linesOf(section: Element): List<ContentsLine> {
        val under = section.findAll("section").flatMap(::linesOf)
        val title = section.find("title")?.text().orEmpty()
        return if (title.isBlank()) under else listOf(ContentsLine(title, hrefOf(section), under))
    }

    /** Where [section] starts: its chapter's file, and its id. */
    private fun hrefOf(section: Element): String {
        val id = section.id
        val chapter = startOf[section]?.name ?: id?.let(chapterOf::get).orEmpty()
        return if (id == null) chapter else "$chapter#$id"
    }

    private fun details(): WebDetails {
        val authors =
            titleInfo
                ?.findAll("author")
                .orEmpty()
                .map { author ->
                    NAMES.mapNotNull { author.find(it)?.text()?.ifBlank { null } }
                        .joinToString(" ")
                        .ifBlank { author.find("nickname")?.text().orEmpty() }
                }
                .filter { it.isNotBlank() }
        val sequence = titleInfo?.find("sequence")
        val published = fiction.description?.find("publish-info")
        return WebDetails(
            title = bookTitle,
            identifier = identifier,
            language = titleInfo?.find("lang")?.text().orEmpty().ifBlank { "und" },
            authors = authors,
            series = sequence?.attributes?.get("name").orEmpty().trim(),
            seriesIndex = sequence?.attributes?.get("number")?.trim()?.toDoubleOrNull(),
            description = titleInfo?.find("annotation")?.text().orEmpty(),
            publisher = published?.find("publisher")?.text().orEmpty(),
            date = published?.find("year")?.text().orEmpty(),
        )
    }

    private companion object {
        const val NOTES = "Notes"

        /** Chapters are numbered "chapter-001" and on, so their files sort in order. */
        const val CHAPTER_DIGITS = 3

        /**
         * How much text, in characters, a section can hold before its sections become chapters of
         * their own: some 40 pages on a phone. Changing it moves places in converted books.
         */
        const val SPLIT_LENGTH = 100_000
        val NAMES = listOf("first-name", "middle-name", "last-name")
    }
}

/** Writes the book's elements as XHTML, a chapter at a time. */
private class Fb2Xhtml(
    private val pictures: Map<String, Resource>,
    private val chapterOf: Map<String, String>,
) {
    private val out = StringBuilder()

    fun chapter(part: Part): String {
        out.clear()
        if (part.notes) {
            out.append("<h1 class=\"title\">").append(escape(part.title)).append("</h1>")
            val notes = part.children.single() as Element
            blocks(notes.children.filterNot { it is Element && it.name == "title" }) { 2 }
        } else {
            blocks(part.children) { part.level }
        }
        return out.toString()
    }

    /**
     * Writes [children] as blocks, each element's titles a heading of the level [levelOf] gives;
     * text and inline elements between blocks make paragraphs of their own.
     */
    private fun blocks(children: List<Any>, levelOf: (Element) -> Int) {
        val loose = mutableListOf<Any>()
        for (child in children) {
            if (child is Element && child.name !in INLINE_ELEMENTS) {
                paragraphOf(loose)
                block(child, levelOf(child))
            } else {
                loose += child
            }
        }
        paragraphOf(loose)
    }

    /**
     * Writes [loose] text and inline elements as a paragraph, if they hold anything, then clears
     * them.
     */
    private fun paragraphOf(loose: MutableList<Any>) {
        if (loose.hasContent()) {
            out.append("<p>")
            loose.forEach(::inlineNode)
            out.append("</p>")
        }
        loose.clear()
    }

    /** Writes a block of the book; a section's title is a heading of [level]. */
    private fun block(element: Element, level: Int) {
        val id = idOf(element)
        val name = element.name
        when {
            name == "section" -> section(element, level, id)
            name == "title" -> heading(element, level, id)
            name in PARAGRAPHS -> paragraph(element, PARAGRAPHS[name], id)
            name in WRAPS -> wrap(element, WRAPS.getValue(name), level, id)
            name == "empty-line" -> out.append("<p class=\"empty-line\"$id>&#160;</p>")
            name == "image" -> picture(element, block = true, id)
            name == "table" -> table(element, id)
            else -> {
                out.append("<div$id>")
                blocks(element.children) { level }
                out.append("</div>")
            }
        }
    }

    /** A section, the sections in it a level down. */
    private fun section(element: Element, level: Int, id: String) {
        out.append("<div class=\"section\"$id>")
        blocks(element.children) { if (it.name == "section") level + 1 else level }
        out.append("</div>")
    }

    /** A title, each of its paragraphs a line of the heading, as is any text between them. */
    private fun heading(element: Element, level: Int, id: String) {
        val tag = "h${level.coerceIn(1, MAX_HEADING)}"
        out.append("<$tag class=\"title\"$id>")
        titleLines(element).forEachIndexed { i, line ->
            if (i > 0) out.append("<br/>")
            line.forEach(::inlineNode)
        }
        out.append("</$tag>")
    }

    /** An epigraph, a poem or the like, its own titles a level down. */
    private fun wrap(element: Element, tag: String, level: Int, id: String) {
        out.append("<$tag class=\"${element.name}\"$id>")
        blocks(element.children) { level + 1 }
        out.append("</$tag>")
    }

    private fun paragraph(element: Element, style: String?, id: String) {
        val styled = style?.let { " class=\"$it\"" }.orEmpty()
        out.append("<p$styled$id>")
        inline(element)
        out.append("</p>")
    }

    private fun table(element: Element, id: String) {
        out.append("<table$id>")
        for (row in element.findAll("tr")) {
            out.append("<tr${idOf(row)}>")
            for (cell in row.elements.filter { it.name == "th" || it.name == "td" }) {
                val spans =
                    SPANS.mapNotNull { span ->
                            cell.attributes[span]?.toIntOrNull()?.let { " $span=\"$it\"" }
                        }
                        .joinToString("")
                out.append("<${cell.name}$spans${idOf(cell)}>")
                inline(cell)
                out.append("</${cell.name}>")
            }
            out.append("</tr>")
        }
        out.append("</table>")
    }

    /** Writes the text and inline elements inside [element]. */
    private fun inline(element: Element) {
        element.children.forEach(::inlineNode)
    }

    private fun inlineNode(node: Any) {
        if (node is Element) inlineElement(node) else out.append(escape(node as String))
    }

    private fun inlineElement(element: Element) {
        val id = idOf(element)
        when (element.name) {
            "a" -> link(element, id)
            "image" -> picture(element, block = false, id)
            // Anything else is written as its text, in a span if a link points at it.
            else -> tagged(INLINE[element.name] ?: "span".takeIf { id.isNotEmpty() }, id, element)
        }
    }

    /** [element]'s text and inline elements, in [tag] if there's one. */
    private fun tagged(tag: String?, id: String, element: Element) {
        if (tag != null) out.append("<$tag$id>")
        inline(element)
        if (tag != null) out.append("</$tag>")
    }

    /**
     * A link within the book points at the chapter its target is in, and one to the web or an email
     * address stays as it is; any other is left as its text.
     */
    private fun link(element: Element, id: String) {
        val href = element.href.orEmpty().trim()
        val target =
            when {
                href.startsWith("#") -> {
                    val to = safe(href.removePrefix("#"))
                    chapterOf[to]?.let { "$it#$to" }
                }
                OUTSIDE.containsMatchIn(href) -> href
                else -> null
            }
        if (target == null) return tagged("span".takeIf { id.isNotEmpty() }, id, element)
        val note = if (element.attributes["type"] == "note") " class=\"note\"" else ""
        out.append("<a href=\"${escape(target)}\"$note$id>")
        inline(element)
        out.append("</a>")
    }

    private fun picture(element: Element, block: Boolean, id: String) {
        val picture = element.href?.removePrefix("#")?.let(pictures::get) ?: return
        val alt = escape(element.attributes["alt"].orEmpty())
        if (block) {
            out.append(
                "<div class=\"image\"$id><img src=\"${escape(picture.name)}\" alt=\"$alt\"/></div>"
            )
        } else {
            out.append("<img src=\"${escape(picture.name)}\" alt=\"$alt\"$id/>")
        }
    }

    /** An element's id as an attribute, or nothing if it has none. */
    private fun idOf(element: Element): String = element.id?.let { " id=\"$it\"" }.orEmpty()

    private companion object {
        const val MAX_HEADING = 6
        val SPANS = listOf("colspan", "rowspan")

        /** Links that lead out of the book, and are kept. */
        val OUTSIDE = Regex("^(https?|mailto):", RegexOption.IGNORE_CASE)

        /** The blocks written as paragraphs, with the class each gets. */
        val PARAGRAPHS =
            mapOf(
                "p" to null,
                "v" to "verse",
                "subtitle" to "subtitle",
                "text-author" to "text-author",
                "date" to "date",
            )

        /** The blocks that hold others, with the tag each is written as. */
        val WRAPS =
            mapOf(
                "epigraph" to "div",
                "annotation" to "div",
                "poem" to "div",
                "stanza" to "div",
                "cite" to "blockquote",
            )
        val INLINE =
            mapOf(
                "strong" to "strong",
                "emphasis" to "em",
                "strikethrough" to "del",
                "sub" to "sub",
                "sup" to "sup",
                "code" to "code",
                "style" to "span",
            )

        /** Elements that sit inside a paragraph, which loose ones between blocks make. */
        val INLINE_ELEMENTS = INLINE.keys + "a"
    }
}

/** Counts the bytes read through it, telling [onRead] the total now and then. */
private class CountingStream(private val input: InputStream, private val onRead: (Long) -> Unit) :
    InputStream() {
    private var count = 0L
    private var told = 0L

    override fun read(): Int = input.read().also { if (it >= 0) counted(1) }

    override fun read(b: ByteArray, off: Int, len: Int): Int =
        input.read(b, off, len).also { if (it > 0) counted(it) }

    private fun counted(read: Int) {
        count += read
        if (count - told >= STEP) {
            told = count
            onRead(count)
        }
    }

    override fun close() = input.close()

    private companion object {
        const val STEP = 256L * 1024
    }
}
