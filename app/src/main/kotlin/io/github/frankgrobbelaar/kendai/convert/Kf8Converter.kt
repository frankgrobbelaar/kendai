package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.Exth
import io.github.frankgrobbelaar.kendai.library.KindleFile
import io.github.frankgrobbelaar.kendai.library.KindleHeaders
import io.github.frankgrobbelaar.kendai.library.readingRecords
import io.github.frankgrobbelaar.kendai.library.startsWith
import io.github.frankgrobbelaar.kendai.library.u32
import java.io.ByteArrayOutputStream
import java.io.IOException
import org.jsoup.nodes.Element
import org.jsoup.parser.Parser

/**
 * Writes a KF8 part, an AZW3 book or the newer half of a MOBI, up as web pages. KF8 keeps an EPUB's
 * files in one flow of text: each file's skeleton, with the fragments of its body to be put back in
 * place. Styles and SVG pictures are flows of their own after it, and pictures and fonts are
 * records. Links between them are `kindle:` addresses, which become paths in the EPUB.
 */
internal class Kf8Converter(
    private val kindle: KindleFile,
    private val part: KindleHeaders,
    private val fallbackTitle: String,
) {
    private val resources = KindleResources(kindle, kindle.firstResourceOf(part))

    /** The flows, other than the first, a chapter or another flow links to, by number. */
    private val linkedFlows = sortedMapOf<Int, Flow>()

    fun read(progress: (Float) -> Unit = {}): WebBook {
        val text = KindleText.read(kindle, part, progress)
        val flows = flowsOf(text)
        val files = assemble(flows.first())
        val ncx = contentsIndex()
        val places = Places(files)
        val ncxTargets = ncx?.entries.orEmpty().mapNotNull(::positionOf)
        val links = (files.flatMap { it.positions() } + ncxTargets).associateWith(places::hrefOf)
        val chapters = files.mapIndexed { i, file -> chapterOf(file, i, links, flows) }
        // A flow can link to another, as styles import styles: each is written once.
        val styles = mutableListOf<Resource>()
        val written = mutableSetOf<Int>()
        while (true) {
            val number = linkedFlows.keys.firstOrNull { it !in written } ?: break
            written += number
            styles += flowResource(number, linkedFlows.getValue(number), links, flows)
        }
        val cover = part.exth.number(Exth.COVER)?.let(resources::offset)
        val shown = cover != null && chapters.firstOrNull()?.body?.contains(cover.name) == true
        return WebBook(
            details = kindleDetailsOf(part, fallbackTitle, text),
            chapters = chapters,
            resources = styles + resources.all,
            contents =
                ncx?.let { index -> contentsOf(index) { positionOf(it)?.let(links::get) } }
                    .orEmpty(),
            cover = cover,
            coverPage = cover != null && !shown,
        )
    }

    /** The flows of [text], as the FDST record divides it: the files first, then the others. */
    private fun flowsOf(text: ByteArray): List<ByteArray> {
        val record = part.flows?.let(kindle::record)?.takeIf { it.startsWith(FDST) }
        if (record == null) return listOf(text)
        return readingRecords("The flows are damaged") {
            val table = record.u32(TABLE_AT).toInt()
            val count = record.u32(COUNT_AT).toInt()
            (0 until count).map { i ->
                val at = table + i * FLOW_ENTRY
                val start = record.u32(at).coerceIn(0, text.size.toLong()).toInt()
                val end =
                    record.u32(at + Int.SIZE_BYTES).coerceIn(start.toLong(), text.size.toLong())
                text.copyOfRange(start, end.toInt())
            }
        }
    }

    /**
     * The files of the first flow, each its skeleton with its fragments put back in, in order: a
     * fragment's label says where it goes, counted as the file will be once whole.
     */
    private fun assemble(text: ByteArray): List<KindleFileText> {
        val skeletons = index(part.skeletons) ?: throw IOException("A KF8 book without its files")
        val fragments = index(part.fragments)?.entries.orEmpty()
        var next = 0
        return skeletons.entries.map { skeleton ->
            val (start, length) = rangeOf(skeleton, text.size)
            val file = KindleFileBuilder(text.copyOfRange(start, start + length))
            var from = start + length
            repeat(skeleton.value(FRAGMENT_COUNT) ?: 0) {
                val fragment = fragments.getOrNull(next)
                val insert = (fragment?.label?.toLongOrNull() ?: -1L) - start
                val size = fragment?.values(POSITION)?.getOrNull(1) ?: 0
                // One that's missing, or would go outside its file or past the text, is damage.
                if (insert !in 0..file.size || from + size !in from..text.size) {
                    throw IOException("A fragment is missing or out of place")
                }
                file.insert(next, insert.toInt(), text.copyOfRange(from, from + size))
                from += size
                next++
            }
            file.build()
        }
    }

    private fun rangeOf(skeleton: IndexEntry, size: Int): Pair<Int, Int> {
        val position = skeleton.values(POSITION)
        val start = position.getOrNull(0) ?: throw IOException("A skeleton without its place")
        val length = position.getOrNull(1) ?: 0
        if (start < 0 || length < 0 || start + length > size)
            throw IOException("A skeleton out of place")
        return start to length
    }

    private fun index(at: Int?): KindleIndex? = at?.let {
        KindleIndex.read(kindle, it, part.encoding)
    }

    /** The book's index of its contents, or null if it has none or it can't be read. */
    private fun contentsIndex(): KindleIndex? =
        try {
            index(part.ncx)
        } catch (_: IOException) {
            // The contents are a help, not the book: it's converted without them.
            null
        }

    /** Where a contents entry points: a fragment and how far into it. */
    private fun positionOf(entry: IndexEntry): Position? {
        val values = entry.values(POSITION)
        return if (values.size >= 2) Position(values[0], values[1]) else null
    }

    /** [file] as the chapter at [i], its `kindle:` links made paths and its own head kept. */
    private fun chapterOf(
        file: KindleFileText,
        i: Int,
        links: Map<Position, String?>,
        flows: List<ByteArray>,
    ): Chapter {
        val page = Xhtml.withoutRefused(linked(file.withIds(), links, flows))
        val parts = partsOf(page)
        val title =
            TITLE.find(page)?.groupValues?.get(1)?.let {
                Parser.unescapeEntities(it, false).replace(SPACES, " ").trim()
            }
        return Chapter(
            name = chapterName(i),
            title = title?.ifEmpty { null } ?: headingOf(parts.body) ?: (i + 1).toString(),
            body = parts.body,
            head = parts.head,
            bodyAttributes = parts.bodyAttributes,
        )
    }

    /** [page]'s head, body attributes and body, repaired by jsoup if they aren't XML. */
    private fun partsOf(page: String): PageParts {
        val body = BODY.find(page)
        val html = HTML.find(page)?.groupValues?.get(1).orEmpty()
        // A namespace or a direction the file's <html> gave holds for its body.
        val inherited = HTML_INHERITED.findAll(html).map { it.value.trim() }.toList()
        val bodyAttributes = body?.groupValues?.get(1).orEmpty().trim()
        val parts =
            PageParts(
                    head = kept(HEAD.find(page)?.groupValues?.get(1).orEmpty()),
                    bodyAttributes =
                        (listOf(bodyAttributes) + inherited.filterNot { bodyAttributes.has(it) })
                            .joinToString(" ")
                            .trim(),
                    body = body?.groupValues?.get(2) ?: page,
                )
                .withPrefixes()
        return if (body != null && Xhtml.isWellFormed(parts)) parts
        else Xhtml.repaired(page, ::keepInHead)
    }

    /**
     * [page] with its `kindle:` links made paths: to a place in a chapter, a picture or font, or a
     * flow of styles; an SVG flow shown as a picture is put in the page itself, as SVG shown as a
     * picture can't show the pictures it holds. Kindle's own `aid` attributes go.
     */
    private fun linked(
        page: String,
        links: Map<Position, String?>,
        flows: List<ByteArray>,
        inline: Boolean = true,
    ): String {
        val inlined =
            if (!inline) page
            else
                SVG_PICTURE.replace(page) { match ->
                    val number = base32(match.groupValues[1])
                    val svg = flows.getOrNull(number)?.toString(Charsets.UTF_8)
                    // Only once over: an SVG that shows itself isn't put in again and again.
                    if (number == 0 || svg == null) match.value
                    else linked(XML_DECLARATION.replace(svg, ""), links, flows, inline = false)
                }
        val pointed =
            POS.replace(inlined) { match ->
                links[Position(base32(match.groupValues[1]), base32(match.groupValues[2]))] ?: "#"
            }
        val embedded =
            EMBED.replace(pointed) { match ->
                resources.numbered(base32(match.groupValues[1]))?.name ?: match.value
            }
        val flowed =
            FLOW.replace(embedded) { match ->
                val number = base32(match.groupValues[1])
                if (number !in 1 until flows.size) return@replace match.value
                linkedFlows
                    .getOrPut(number) { Flow.of(match.groupValues[2], flows[number]) }
                    .name(number)
            }
        return TAG.replace(flowed) { it.value.replace(AID, "") }
    }

    /** The flow numbered [number] as a file of the book, its own links made paths. */
    private fun flowResource(
        number: Int,
        flow: Flow,
        links: Map<Position, String?>,
        flows: List<ByteArray>,
    ): Resource {
        val text = linked(flows[number].toString(Charsets.UTF_8), links, flows, inline = false)
        return Resource(flow.name(number), flow.mediaType, text.toByteArray())
    }

    /** What a flow is, as the link to it says, or as it starts. */
    private class Flow(val mediaType: String, val extension: String) {
        fun name(number: Int) = "flow-$number.$extension"

        companion object {
            fun of(mime: String, bytes: ByteArray): Flow =
                when {
                    "svg" in mime -> Flow("image/svg+xml", "svg")
                    "css" in mime -> Flow("text/css", "css")
                    bytes.startsWith(SVG_START) || bytes.startsWith(XML_START) ->
                        Flow("image/svg+xml", "svg")
                    else -> Flow("text/css", "css")
                }

            private val SVG_START = "<svg".toByteArray()
            private val XML_START = "<?xml".toByteArray()
        }
    }

    /**
     * The places in the files that links point at, as paths to chapters: each place is the element
     * whose tag starts there, given an id if it has none.
     */
    private class Places(private val files: List<KindleFileText>) {
        private val fragments: Map<Int, Pair<Int, Int>> =
            files
                .withIndex()
                .flatMap { (i, file) ->
                    file.starts.map { (fragment, start) -> fragment to (i to start) }
                }
                .toMap()

        fun hrefOf(position: Position): String? {
            val (file, start) = fragments[position.fragment] ?: return null
            val id = files[file].idAt(start + position.offset, position.id)
            return chapterName(file) + id?.let { "#$it" }.orEmpty()
        }
    }

    /** Whether these attributes have the one [attribute] sets, with any value. */
    private fun String.has(attribute: String): Boolean =
        Regex("""(^|\s)${Regex.escape(attribute.substringBefore('='))}=""").containsMatchIn(this)

    /** What a chapter's head keeps of its file's: its styles, and the size of a fixed page. */
    private fun kept(head: String): String =
        HEAD_KEPT.findAll(head)
            .map { it.value }
            .filter { !it.startsWith("<link", ignoreCase = true) || STYLESHEET.containsMatchIn(it) }
            .filter { !it.startsWith("<meta", ignoreCase = true) || VIEWPORT.containsMatchIn(it) }
            .joinToString("\n")

    private fun keepInHead(element: Element): Boolean =
        when (element.normalName()) {
            "style" -> true
            "link" -> element.attr("rel").contains("stylesheet", ignoreCase = true)
            "meta" -> element.attr("name").equals("viewport", ignoreCase = true)
            else -> false
        }

    private companion object {
        const val TABLE_AT = 4
        const val COUNT_AT = 8
        const val FLOW_ENTRY = 8
        const val FRAGMENT_COUNT = 1
        const val POSITION = 6
        val FDST = "FDST".toByteArray(Charsets.ISO_8859_1)
        val POS = Regex("kindle:pos:fid:([0-9A-V]{4}):off:([0-9A-V]{10})")
        val EMBED = Regex("""kindle:embed:([0-9A-V]{4})(?:\?mime=[^"')\s]*)?""")
        val FLOW = Regex("""kindle:flow:([0-9A-V]{4})(?:\?mime=([^"')\s]*))?""")
        val SVG_PICTURE =
            Regex("""<img\b[^>]*?\bsrc="kindle:flow:([0-9A-V]{4})\?mime=image/svg\+xml"[^>]*>""")
        val XML_DECLARATION = Regex("""<\?xml[^>]*\?>""")
        val TAG = Regex("<[A-Za-z][^>]*>")
        val AID = Regex("""\said="[^"]*"""")
        val TITLE =
            Regex(
                "<title[^>]*>(.*?)</title>",
                setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
            )
        val HTML = Regex("<html\\b([^>]*)>", RegexOption.IGNORE_CASE)
        val HTML_INHERITED = Regex("""\s(?:xmlns:[\w-]+|dir)="[^"]*"""")
        val HEAD =
            Regex(
                "<head\\b[^>]*>(.*?)</head>",
                setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
            )
        val BODY =
            Regex(
                "<body\\b([^>]*)>(.*)</body>",
                setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
            )
        val HEAD_KEPT =
            Regex(
                """<style\b[^>]*>.*?</style>|<link\b[^>]*>|<meta\b[^>]*>""",
                setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
            )
        val STYLESHEET = Regex("""rel="[^"]*stylesheet""", RegexOption.IGNORE_CASE)
        val VIEWPORT = Regex("""name="viewport"""", RegexOption.IGNORE_CASE)
    }
}

/** A place a KF8 link points at: a fragment, and how far into it in bytes. */
internal data class Position(val fragment: Int, val offset: Int) {
    /** The id given to the element there, if it has none. */
    val id: String
        get() = "kindle-$fragment-$offset"
}

/**
 * Puts one of a KF8 book's files back together: its [skeleton], with each fragment put in where its
 * place says, counted as the whole file has it. Fragments come in the order they're in the file, so
 * it's built from the front, each byte moved once; one out of order costs a copy.
 */
internal class KindleFileBuilder(skeleton: ByteArray) {
    /** The front of the file, which fragments to come go after. */
    private val front = ByteArrayOutputStream(skeleton.size)

    /** The rest of the file, in pieces, after the last place a fragment went in. */
    private val rest = ArrayDeque(listOf(Piece(skeleton)))
    private var restSize = skeleton.size

    /** Where each fragment put in starts, in order, and its number. */
    private val starts = mutableListOf<Int>()
    private val numbers = mutableListOf<Int>()

    val size: Int
        get() = front.size() + restSize

    /** Puts [fragment], numbered [number], in at [at]; what was there and after moves along. */
    fun insert(number: Int, at: Int, fragment: ByteArray) {
        require(at in 0..size) { "A fragment out of place" }
        if (at >= front.size()) moveToFront(at - front.size()) else moveToRest(at)
        rest.addFirst(Piece(fragment))
        restSize += fragment.size
        // The starts are kept in order, so the ones this fragment moves along are the last; in
        // order, there are none.
        var i = starts.size
        while (i > 0 && starts[i - 1] >= at) {
            i--
            starts[i] += fragment.size
        }
        starts.add(i, at)
        numbers.add(i, number)
    }

    /** The file, whole, with where each fragment starts in it. */
    fun build(): KindleFileText {
        moveToFront(restSize)
        return KindleFileText(front.toByteArray(), numbers.zip(starts).toMap())
    }

    private fun moveToFront(count: Int) {
        var left = count
        while (left > 0) {
            val piece = rest.first()
            val taken = minOf(left, piece.bytes.size - piece.from)
            front.write(piece.bytes, piece.from, taken)
            piece.from += taken
            left -= taken
            restSize -= taken
            if (piece.from == piece.bytes.size) rest.removeFirst()
        }
    }

    /** Moves what's in front from [at] on back to the rest, for a fragment out of order. */
    private fun moveToRest(at: Int) {
        val all = front.toByteArray()
        front.reset()
        front.write(all, 0, at)
        rest.addFirst(Piece(all, at))
        restSize += all.size - at
    }

    /** Some of the file's bytes: those of [bytes] [from] on. */
    private class Piece(val bytes: ByteArray, var from: Int = 0)
}

/**
 * One of a KF8 book's files, put back together: its [bytes], with where each fragment [starts], by
 * number; and the ids given to elements links point at.
 */
internal class KindleFileText(private val bytes: ByteArray, val starts: Map<Int, Int>) {
    private val ids = sortedMapOf<Int, String>()

    /** The places in other files and this one that this file's links point at. */
    fun positions(): List<Position> =
        LINK.findAll(String(bytes, Charsets.ISO_8859_1))
            .map { Position(base32(it.groupValues[1]), base32(it.groupValues[2])) }
            .toList()

    /**
     * The id of the element whose tag starts at [at], or at the tag before it: its own, or
     * [wanted], which it's given. Null for a place before the body, which the file's start does
     * for.
     */
    fun idAt(at: Int, wanted: String): String? {
        val start = tagStartAt(at) ?: return null
        val end = tagEnd(start) ?: return null
        val tag = String(bytes, start, end - start, Charsets.UTF_8)
        val name = NAME.find(tag)?.groupValues?.get(1) ?: return null
        if (name.lowercase() in BEFORE_BODY) return null
        ID.find(tag)?.let {
            return it.groupValues[1].ifEmpty { it.groupValues[2] }
        }
        return ids.getOrPut(start + 1 + name.length) { wanted }
    }

    /** The file's text, with the ids links need given. */
    fun withIds(): String {
        val out = StringBuilder()
        var from = 0
        for ((at, id) in ids) {
            out.append(String(bytes, from, at - from, Charsets.UTF_8))
            out.append(" id=\"").append(escape(id)).append('"')
            from = at
        }
        out.append(String(bytes, from, bytes.size - from, Charsets.UTF_8))
        return out.toString()
    }

    /** Where the start tag at [at], or the last one before it, begins. */
    private fun tagStartAt(at: Int): Int? {
        if (at !in bytes.indices) return null
        var i = at
        while (i >= 0) {
            if (bytes[i] == LT && i + 1 < bytes.size && bytes[i + 1].toInt().toChar().isLetter())
                return i
            i--
        }
        return null
    }

    /** Where the tag starting at [start] ends, just past its `>`, minding quoted values. */
    private fun tagEnd(start: Int): Int? {
        var quote: Byte? = null
        for (i in start + 1 until bytes.size) {
            val b = bytes[i]
            when {
                quote != null -> if (b == quote) quote = null
                b == QUOTE || b == APOSTROPHE -> quote = b
                b == GT -> return i + 1
            }
        }
        return null
    }

    private companion object {
        const val LT = '<'.code.toByte()
        const val GT = '>'.code.toByte()
        const val QUOTE = '"'.code.toByte()
        const val APOSTROPHE = '\''.code.toByte()
        val LINK = Regex("kindle:pos:fid:([0-9A-V]{4}):off:([0-9A-V]{10})")
        val NAME = Regex("^<([A-Za-z][^\\s/>]*)")
        val ID = Regex("""\sid\s*=\s*(?:"([^"]*)"|'([^']*)')""")
        val BEFORE_BODY = setOf("html", "head", "title", "meta", "link", "style", "script")
    }
}

/** A KF8 link's number, written in base 32 with the digits 0-9 and A-V. */
internal fun base32(digits: String): Int =
    digits.fold(0) { value, digit -> value * BASE + Character.digit(digit, BASE) }

/** The name of the chapter at [i], numbered from 1, so the files sort in order. */
internal fun chapterName(i: Int): String =
    "chapter-${(i + 1).toString().padStart(CHAPTER_DIGITS, '0')}.xhtml"

/** The text of the first heading in [body], or null if it has none. */
internal fun headingOf(body: String): String? =
    HEADING.find(body)
        ?.groupValues
        ?.get(1)
        ?.let { Parser.unescapeEntities(it.replace(TAGS, " "), false) }
        ?.replace(SPACES, " ")
        ?.trim()
        ?.ifEmpty { null }

private const val BASE = 32
private const val CHAPTER_DIGITS = 3
private val HEADING =
    Regex(
        "<h[1-6]\\b[^>]*>(.*?)</h[1-6]>",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )
private val TAGS = Regex("<[^>]*>")
private val SPACES = Regex("\\s+")
