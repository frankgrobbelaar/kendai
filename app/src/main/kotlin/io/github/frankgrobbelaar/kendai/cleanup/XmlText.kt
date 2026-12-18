package io.github.frankgrobbelaar.kendai.cleanup

import java.io.IOException
import java.io.Reader
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CharsetDecoder
import java.nio.charset.CodingErrorAction
import java.nio.charset.IllegalCharsetNameException
import java.nio.charset.UnsupportedCharsetException

/*
 * XML read as its own text, piece by piece, so what's changed is written back and the rest keeps
 * every character it had: what a book's details are written into, an EPUB's package document, an
 * FB2's description, a comic's ComicInfo.xml and a PDF's XMP. A parser would read the same XML
 * well enough, but writing it back would lose how it was written: its quotes, its entities, its
 * spacing and its order.
 */

/** A piece of XML as it was written: text, a tag, or anything else, such as a comment. */
internal sealed interface XmlToken {
    val text: String

    /** Text, [cdata] or not, a comment, a processing instruction or a declaration. */
    data class Raw(override val text: String, val kind: RawKind) : XmlToken

    /** A start tag, or an empty element's tag if it's [empty], for the element called [name]. */
    data class Start(override val text: String, val name: String, val empty: Boolean) : XmlToken

    data class End(override val text: String, val name: String) : XmlToken
}

/** What a [XmlToken.Raw] is: text, as written, entities and all; CDATA; or anything else. */
internal enum class RawKind {
    Text,
    CData,
    Other,
}

/**
 * The XML [reader] reads, a token at a time, each with its text as written, so it can be written
 * again as it was. It reads past what a well-formed document wouldn't have, as FB2 books made by
 * hand do: a `<` that starts no tag is text, and a tag that's never closed is its text to the end.
 * Long runs of text, such as an FB2's pictures, come in pieces.
 */
internal class XmlTokens(private val reader: Reader) {
    private val buffer = CharArray(BUFFER)
    private var start = 0
    private var end = 0

    /** The next token, or null at the end. */
    fun next(): XmlToken? {
        if (!fill(1)) return null
        if (buffer[start] != '<' || !startsTag()) return text()
        return when {
            sees("<!--") -> XmlToken.Raw(until("-->"), RawKind.Other)
            sees("<![CDATA[") -> XmlToken.Raw(until("]]>"), RawKind.CData)
            sees("<!DOCTYPE") -> XmlToken.Raw(doctype(), RawKind.Other)
            sees("<?") -> XmlToken.Raw(until("?>"), RawKind.Other)
            sees("<!") -> XmlToken.Raw(tag(), RawKind.Other)
            sees("</") -> tag().let { XmlToken.End(it, nameOf(it, from = 2)) }
            else -> tag().let { XmlToken.Start(it, nameOf(it, from = 1), it.endsWith("/>")) }
        }
    }

    /** Every token left. */
    fun all(): List<XmlToken> = generateSequence(::next).toList()

    /** Whether the `<` at the start of what's left starts a tag, rather than being a stray one. */
    private fun startsTag(): Boolean {
        if (!fill(2)) return false
        val c = buffer[start + 1]
        return c in TAG_STARTS || c.isLetter()
    }

    private fun text(): XmlToken {
        val text = StringBuilder()
        // A stray `<` that starts no tag is the first of the text.
        if (buffer[start] == '<') text.append(buffer[start++])
        while (text.length < CHUNK && fill(1)) {
            var at = start
            while (at < end && buffer[at] != '<' && text.length + (at - start) < CHUNK) at++
            text.append(buffer, start, at - start)
            start = at
            if (at < end && buffer[at] == '<') break
        }
        return XmlToken.Raw(text.toString(), RawKind.Text)
    }

    /** What's left, up to and with [terminator], or to the end if it never comes. */
    private fun until(terminator: String): String {
        val text = StringBuilder()
        while (fill(1)) {
            text.append(buffer[start++])
            if (text.length >= terminator.length && text.endsWith(terminator)) break
        }
        return text.toString()
    }

    /** A tag, to the `>` that ends it outside any quoted value. */
    private fun tag(): String {
        val text = StringBuilder()
        var quote = NONE
        while (fill(1)) {
            val c = buffer[start++]
            text.append(c)
            when {
                quote != NONE -> if (c == quote) quote = NONE
                c == '"' || c == '\'' -> quote = c
                c == '>' -> break
            }
        }
        return text.toString()
    }

    /** A document type declaration, with any internal subset in brackets. */
    private fun doctype(): String {
        val text = StringBuilder()
        var quote = NONE
        var depth = 0
        while (fill(1)) {
            val c = buffer[start++]
            text.append(c)
            when {
                quote != NONE -> if (c == quote) quote = NONE
                c == '"' || c == '\'' -> quote = c
                c == '[' -> depth++
                c == ']' -> depth--
                c == '>' && depth <= 0 -> break
            }
        }
        return text.toString()
    }

    /** Whether what's left starts with [text]. */
    private fun sees(text: String): Boolean =
        fill(text.length) && text.indices.all { buffer[start + it] == text[it] }

    /** Whether at least [count] characters are buffered, reading more if they aren't. */
    private fun fill(count: Int): Boolean {
        if (end - start >= count) return true
        if (start > 0) {
            buffer.copyInto(buffer, 0, start, end)
            end -= start
            start = 0
        }
        while (end - start < count) {
            val read = reader.read(buffer, end, buffer.size - end)
            if (read < 0) return false
            end += read
        }
        return true
    }

    private companion object {
        const val BUFFER = 64 * 1024
        const val CHUNK = 64 * 1024
        const val NONE = '\u0000'

        /** What can follow a `<` that starts a tag, besides a letter. */
        val TAG_STARTS = setOf('/', '!', '?', '_', ':')
    }
}

/** A tag's element name: what follows `<` or `</` up to a space, `/` or `>`. */
private fun nameOf(tag: String, from: Int): String {
    var at = from
    while (at < tag.length && !tag[at].isWhitespace() && tag[at] !in TAG_END) at++
    return tag.substring(from, at)
}

/** A piece of an XML document: an element, or anything else as it was written. */
internal sealed interface XmlNode {
    fun writeTo(out: StringBuilder)
}

/** Text, CDATA, a comment, a processing instruction or a declaration, as written. */
internal class XmlRaw(val text: String, val kind: RawKind = RawKind.Text) : XmlNode {
    /** Whether it's only white space between elements. */
    val blank: Boolean
        get() = kind == RawKind.Text && text.isBlank()

    override fun writeTo(out: StringBuilder) {
        out.append(text)
    }
}

/**
 * An element: its start tag as written, until it's changed, what's in it, and its end tag, which an
 * empty element's tag, or one never closed, hasn't.
 */
internal class XmlElement(
    startTag: String,
    val name: String,
    val children: MutableList<XmlNode> = mutableListOf(),
    var endTag: String? = null,
) : XmlNode {
    var startTag: String = startTag
        private set

    /** Its name without its namespace prefix: `dc:title` is `title`. */
    val local: String
        get() = name.substringAfter(':')

    /** Its namespace prefix with its colon, `dc:`, or nothing. */
    val prefix: String
        get() = if (':' in name) name.substringBefore(':') + ":" else ""

    val elements: List<XmlElement>
        get() = children.filterIsInstance<XmlElement>()

    /** The first element in it called [local], whatever its prefix. */
    fun child(local: String): XmlElement? = elements.find { it.local == local }

    /** The elements in it called [local], whatever their prefix. */
    fun children(local: String): List<XmlElement> = elements.filter { it.local == local }

    /** It and every element inside it, in document order. */
    fun all(): Sequence<XmlElement> = sequence {
        yield(this@XmlElement)
        for (element in elements) yieldAll(element.all())
    }

    /** Its attributes, by their names as written, with their values. */
    val attributes: List<Pair<String, String>>
        get() = attributesOf(startTag).map { it.name to decodeXml(it.value) }

    /** The value of its attribute called [name], as written with any prefix. */
    fun attribute(name: String): String? = attributes.find { it.first == name }?.second

    /** Its attribute whose name is [local] after any prefix, as `l:href` is `href`, by its name. */
    fun attributeNamed(local: String): Pair<String, String>? = attributes.find {
        it.first.substringAfter(':') == local
    }

    /** Gives it the attribute [name] with [value], in place of the one it had, if it had one. */
    fun setAttribute(name: String, value: String) {
        val tag = startTag
        val old = attributesOf(tag).find { it.name == name }
        startTag =
            if (old != null) {
                val quote = tag[old.valueStart - 1].takeIf { it == '"' || it == '\'' } ?: '"'
                tag.substring(0, old.valueStart) +
                    escapeXml(value, quote) +
                    tag.substring(old.valueEnd)
            } else {
                val close = if (tag.endsWith("/>")) tag.length - 2 else tag.length - 1
                var at = close
                while (at > 0 && tag[at - 1].isWhitespace()) at--
                tag.substring(0, at) + " $name=\"${escapeXml(value, '"')}\"" + tag.substring(at)
            }
    }

    fun removeAttribute(name: String) {
        val tag = startTag
        val old = attributesOf(tag).find { it.name == name } ?: return
        var from = old.nameStart
        while (from > 0 && tag[from - 1].isWhitespace()) from--
        val quoted =
            old.valueEnd < tag.length && (tag[old.valueEnd] == '"' || tag[old.valueEnd] == '\'')
        startTag = tag.substring(0, from) + tag.substring(old.valueEnd + if (quoted) 1 else 0)
    }

    /** Its text, and its elements', entities read, comments left out. */
    val text: String
        get() = buildString {
            fun walk(node: XmlNode) {
                when (node) {
                    is XmlElement -> node.children.forEach(::walk)
                    is XmlRaw ->
                        when (node.kind) {
                            RawKind.Text -> append(decodeXml(node.text))
                            RawKind.CData -> append(node.text.removeSurrounding(CDATA, "]]>"))
                            RawKind.Other -> Unit
                        }
                }
            }
            walk(this@XmlElement)
        }

    /** Makes [value] all that's in it. */
    fun setText(value: String) {
        children.clear()
        children += XmlRaw(escapeXml(value))
        close()
    }

    /** Makes [nodes] all that's in it. */
    fun setChildren(nodes: List<XmlNode>) {
        children.clear()
        children += nodes
        close()
    }

    /** Gives an empty element's tag, or one never closed, an end tag, so it can hold something. */
    private fun close() {
        if (endTag != null) return
        if (startTag.endsWith("/>")) {
            var at = startTag.length - 2
            while (at > 0 && startTag[at - 1].isWhitespace()) at--
            startTag = startTag.substring(0, at) + ">"
        }
        endTag = "</$name>"
    }

    /** Takes [child] out, with the space before it, so the lines either side close up. */
    fun remove(child: XmlElement) {
        val at = children.indexOf(child)
        if (at < 0) return
        children.removeAt(at)
        if (at > 0 && (children[at - 1] as? XmlRaw)?.blank == true) children.removeAt(at - 1)
    }

    /** Puts [child] after its last element, set in as that one is. */
    fun append(child: XmlElement) {
        close()
        val last = children.indexOfLast { it is XmlElement }
        if (last < 0) {
            // Before the space that ends it, if it's only space: `<a>\n</a>`.
            val at =
                if (children.lastOrNull().let { it is XmlRaw && it.blank }) children.size - 1
                else children.size
            val indent = (children.getOrNull(at) as? XmlRaw)?.text?.let { it + INDENT }
            children.addAll(at, listOfNotNull(indent?.let(::XmlRaw), child))
        } else {
            insertAt(last + 1, child, indentOf(last))
        }
    }

    /** Puts [child] before [sibling], one of its elements, set in as [sibling] is. */
    fun insertBefore(child: XmlElement, sibling: XmlElement) {
        val at = children.indexOf(sibling)
        require(at >= 0) { "${sibling.name} isn't in $name" }
        val indent = indentOf(at)
        children.add(at, child)
        if (indent != null) children.add(at + 1, XmlRaw(indent))
    }

    /** Puts [child] after [sibling], one of its elements, set in as [sibling] is. */
    fun insertAfter(child: XmlElement, sibling: XmlElement) {
        val at = children.indexOf(sibling)
        require(at >= 0) { "${sibling.name} isn't in $name" }
        insertAt(at + 1, child, indentOf(at))
    }

    private fun insertAt(at: Int, child: XmlElement, indent: String?) {
        children.addAll(at, listOfNotNull(indent?.let(::XmlRaw), child))
    }

    /** The space before the child at [index] that sets it in, if there's only space before it. */
    private fun indentOf(index: Int): String? =
        (children.getOrNull(index - 1) as? XmlRaw)?.takeIf { it.blank }?.text

    override fun writeTo(out: StringBuilder) {
        out.append(startTag)
        children.forEach { it.writeTo(out) }
        endTag?.let(out::append)
    }

    override fun toString(): String = buildString { writeTo(this) }

    companion object {
        /**
         * A new element called [name], with [attributes], holding [text], or [children], or
         * nothing, as an empty element's tag.
         */
        fun of(
            name: String,
            vararg attributes: Pair<String, String>,
            text: String? = null,
            children: List<XmlNode> = emptyList(),
        ): XmlElement {
            val written =
                attributes.joinToString("") { (key, value) ->
                    " $key=\"${escapeXml(value, '"')}\""
                }
            val empty = text == null && children.isEmpty()
            val element =
                XmlElement(
                    startTag = "<$name$written${if (empty) "/>" else ">"}",
                    name = name,
                    endTag = if (empty) null else "</$name>",
                )
            if (text != null) element.children += XmlRaw(escapeXml(text))
            element.children += children
            return element
        }

        private const val CDATA = "<![CDATA["
        private const val INDENT = "  "
    }
}

/**
 * An XML document, or a part of one, read from its [nodes], written back as it was but for what
 * changed.
 */
internal class XmlDocument(val nodes: MutableList<XmlNode>) {
    /** Its first element: the document's root. */
    val root: XmlElement?
        get() = nodes.firstNotNullOfOrNull { it as? XmlElement }

    /** Every element in it, in document order. */
    fun all(): Sequence<XmlElement> =
        nodes.asSequence().filterIsInstance<XmlElement>().flatMap { it.all() }

    /** The ids its elements have, so a new one can be given one none of them has. */
    fun ids(): Set<String> = all().mapNotNull { it.attribute("id") }.toSet()

    override fun toString(): String = buildString { nodes.forEach { it.writeTo(this) } }

    companion object {
        fun parse(text: String): XmlDocument = of(XmlTokens(StringReader(text)).all())

        /**
         * The document [tokens] make: an end tag closes the element it names, and any left open
         * inside it, which then have no end tag; one that closes nothing is kept as written.
         */
        fun of(tokens: List<XmlToken>): XmlDocument {
            val top = mutableListOf<XmlNode>()
            val open = ArrayDeque<XmlElement>()
            fun add(node: XmlNode) {
                (open.lastOrNull()?.children ?: top) += node
            }
            for (token in tokens) {
                when (token) {
                    is XmlToken.Raw -> add(XmlRaw(token.text, token.kind))
                    is XmlToken.Start -> {
                        val element = XmlElement(token.text, token.name)
                        add(element)
                        if (!token.empty) open.addLast(element)
                    }
                    is XmlToken.End -> {
                        val at = open.indexOfLast { it.name == token.name }
                        if (at < 0) {
                            add(XmlRaw(token.text, RawKind.Other))
                        } else {
                            while (open.size > at + 1) open.removeLast()
                            open.removeLast().endTag = token.text
                        }
                    }
                }
            }
            return XmlDocument(top)
        }
    }
}

/**
 * An attribute in a tag, by its [name] as written, its [value] as written, between quotes, and
 * where they are in the tag.
 */
private class TagAttribute(
    val name: String,
    val nameStart: Int,
    val valueStart: Int,
    val valueEnd: Int,
    val value: String,
)

/** The attributes in a start [tag], as written. */
private fun attributesOf(tag: String): List<TagAttribute> {
    val scan = TagScan(tag)
    // Past the element's name.
    scan.skipWhile { !it.isWhitespace() && it !in TAG_END }
    val attributes = mutableListOf<TagAttribute>()
    while (true) {
        scan.skipWhile(Char::isWhitespace)
        val next = scan.peek()
        if (next == null || next in TAG_END) break
        attributes += scan.attribute()
    }
    return attributes
}

/** Reading a [tag]'s attributes, one after the other. */
private class TagScan(private val tag: String) {
    private var at = 1

    fun peek(): Char? = tag.getOrNull(at)

    fun skipWhile(test: (Char) -> Boolean) {
        while (at < tag.length && test(tag[at])) at++
    }

    /** The attribute that starts here, with its value, or without one, as HTML has some. */
    fun attribute(): TagAttribute {
        val nameStart = at
        // Always at least a character, so a stray one can't stop the scan.
        at++
        skipWhile { it != '=' && !it.isWhitespace() && it !in TAG_END }
        val name = tag.substring(nameStart, at)
        val nameEnd = at
        skipWhile(Char::isWhitespace)
        if (peek() != '=') return TagAttribute(name, nameStart, nameEnd, nameEnd, "")
        at++
        skipWhile(Char::isWhitespace)
        val quote = peek()
        val valueStart: Int
        val valueEnd: Int
        if (quote == '"' || quote == '\'') {
            valueStart = at + 1
            valueEnd = tag.indexOf(quote, valueStart).let { if (it < 0) tag.length else it }
            at = valueEnd + 1
        } else {
            valueStart = at
            skipWhile { !it.isWhitespace() && it != '>' }
            valueEnd = at
        }
        return TagAttribute(
            name,
            nameStart,
            valueStart,
            valueEnd,
            tag.substring(valueStart, valueEnd),
        )
    }
}

/** What ends a tag's attributes: `/>` or `>`. */
private val TAG_END = setOf('/', '>')

/**
 * [text] as XML has it written, its markup characters as entities, and [quote] too if it's in one.
 */
internal fun escapeXml(text: String, quote: Char? = null): String =
    buildString(text.length) {
        for (c in text) {
            val entity = MARKUP[c] ?: QUOTES[c]?.takeIf { c == quote }
            when {
                entity != null -> append(entity)
                // Characters XML 1.0 can't hold at all, such as a stray control character pasted
                // in, are left out.
                xmlHolds(c) -> append(c)
            }
        }
    }

/** Whether XML 1.0 can hold [c]: not a control character but for space's, nor a non-character. */
private fun xmlHolds(c: Char): Boolean =
    if (c < ' ') c in SPACE_CONTROLS else c != '\uFFFE' && c != '\uFFFF'

private val MARKUP = mapOf('&' to "&amp;", '<' to "&lt;", '>' to "&gt;")
private val QUOTES = mapOf('"' to "&quot;", '\'' to "&apos;")
private val SPACE_CONTROLS = setOf('\t', '\n', '\r')

/** [text] as written in XML, with its predefined entities and character references read. */
internal fun decodeXml(text: String): String {
    if ('&' !in text) return text
    return ENTITY.replace(text) { match ->
        val name = match.groupValues[1]
        when {
            name == "lt" -> "<"
            name == "gt" -> ">"
            name == "amp" -> "&"
            name == "quot" -> "\""
            name == "apos" -> "'"
            name.startsWith("#x") || name.startsWith("#X") ->
                name.substring(2).toIntOrNull(HEX)?.let(::codePoint) ?: match.value
            name.startsWith("#") -> name.substring(1).toIntOrNull()?.let(::codePoint) ?: match.value
            // One a DTD would define, which isn't read: kept as it's written.
            else -> match.value
        }
    }
}

private fun codePoint(code: Int): String? =
    if (Character.isValidCodePoint(code)) String(Character.toChars(code)) else null

private val ENTITY = Regex("&(#?[A-Za-z0-9]+);")
private const val HEX = 16

/** The namespaces of the XML read here, by their names. */
internal object Namespaces {
    const val DC = "http://purl.org/dc/elements/1.1/"
    const val XLINK = "http://www.w3.org/1999/xlink"
    const val RDF = "http://www.w3.org/1999/02/22-rdf-syntax-ns#"
}

/**
 * The prefix, with its colon, that [namespace] has where [elements], from the outermost in, are:
 * the one declared nearest; null if none is, or `""` where it's the default namespace.
 */
internal fun prefixFor(namespace: String, elements: List<XmlElement>): String? =
    elements.asReversed().firstNotNullOfOrNull { element ->
        element.attributes.firstNotNullOfOrNull { (name, value) ->
            when {
                value != namespace -> null
                name == "xmlns" -> ""
                name.startsWith("xmlns:") -> name.removePrefix("xmlns:") + ":"
                else -> null
            }
        }
    }

/**
 * XML's [bytes] as text, in the encoding their byte order mark or declaration says, or UTF-8 if
 * neither does. Fails if they aren't text in that encoding, rather than change any of it.
 */
internal fun xmlTextOf(bytes: ByteArray): String {
    val (charset, mark) = xmlCharsetOf(bytes)
    return strictDecoder(charset).decode(ByteBuffer.wrap(bytes, mark, bytes.size - mark)).toString()
}

/**
 * XML's [bytes] as text, as [xmlTextOf] reads them; or, if they aren't text in the encoding they
 * say, or UTF-8 when they say none, as Windows writes Western letters, a byte each, as a tool that
 * didn't say, or said wrongly, most likely wrote them, which reads any bytes, keeping them all.
 */
internal fun xmlTextOrWindows(bytes: ByteArray): String =
    try {
        xmlTextOf(bytes)
    } catch (_: IOException) {
        bytes.toString(Charset.forName("windows-1252"))
    }

/**
 * The encoding XML whose first bytes are [head] is in, and how many bytes its byte order mark
 * takes: as its mark says, or else its declaration; UTF-8 if neither does, as XML has it.
 */
internal fun xmlCharsetOf(head: ByteArray): Pair<Charset, Int> {
    fun starts(vararg bytes: Int) =
        head.size >= bytes.size && bytes.indices.all { head[it] == bytes[it].toByte() }
    return MARKS.entries
        .firstOrNull { starts(*it.key) }
        ?.let { (mark, charset) ->
            // A mark that's "<?" in UTF-16 isn't one, but the declaration's start.
            charset to if (mark[0] == LESS_THAN || mark[1] == LESS_THAN) 0 else mark.size
        } ?: (declaredCharset(String(head, Charsets.ISO_8859_1)) to 0)
}

/** How XML starts in encodings that say so in its first bytes, and what each says. */
private val MARKS =
    mapOf(
        intArrayOf(0xEF, 0xBB, 0xBF) to Charsets.UTF_8,
        intArrayOf(0xFE, 0xFF) to Charsets.UTF_16BE,
        intArrayOf(0xFF, 0xFE) to Charsets.UTF_16LE,
        // "<?", with no mark, in UTF-16.
        intArrayOf(0x00, 0x3C, 0x00, 0x3F) to Charsets.UTF_16BE,
        intArrayOf(0x3C, 0x00, 0x3F, 0x00) to Charsets.UTF_16LE,
    )

private const val LESS_THAN = 0x3C

/**
 * The encoding [head]'s XML declaration names, UTF-8 if it names none. One that says UTF-16 but is
 * written in single bytes, as its declaration being read here shows, is UTF-8.
 */
private fun declaredCharset(head: String): Charset {
    val declaration = DECLARATION.find(head.trimStart()) ?: return Charsets.UTF_8
    val name =
        ENCODING.find(declaration.value)?.groupValues?.get(2)?.trim() ?: return Charsets.UTF_8
    if (
        name.startsWith("UTF-16", ignoreCase = true) || name.startsWith("UTF-32", ignoreCase = true)
    ) {
        return Charsets.UTF_8
    }
    return try {
        Charset.forName(name)
    } catch (e: IllegalCharsetNameException) {
        throw IOException("XML in an encoding Android doesn't know: $name", e)
    } catch (e: UnsupportedCharsetException) {
        throw IOException("XML in an encoding Android doesn't know: $name", e)
    }
}

/** A decoder for [charset] that fails on bytes that aren't text in it, rather than change them. */
internal fun strictDecoder(charset: Charset): CharsetDecoder =
    charset
        .newDecoder()
        .onMalformedInput(CodingErrorAction.REPORT)
        .onUnmappableCharacter(CodingErrorAction.REPORT)

/**
 * [declaration], an XML declaration, saying the document is in UTF-8, as it's written now; one that
 * names no encoding says so already.
 */
internal fun inUtf8(declaration: String): String =
    ENCODING.replace(declaration) { match ->
        "encoding=${match.groupValues[1]}UTF-8${match.groupValues[1]}"
    }

/** Whether [token] is the XML declaration, which only the start of a document has. */
internal fun isDeclaration(token: XmlToken): Boolean =
    token is XmlToken.Raw &&
        token.kind == RawKind.Other &&
        token.text.startsWith("<?xml") &&
        token.text.getOrNull(XML_DECLARATION.length)?.let { it.isWhitespace() || it == '?' } == true

/**
 * [text], an XML document, saying it's in UTF-8 in its declaration, if it has one: found after any
 * white space before it, as its encoding is.
 */
internal fun declaredUtf8(text: String): String {
    val start = text.length - text.trimStart().length
    val declaration = DECLARATION.find(text.substring(start)) ?: return text
    return text.substring(0, start) +
        inUtf8(declaration.value) +
        text.substring(start + declaration.range.last + 1)
}

private const val XML_DECLARATION = "<?xml"
private val DECLARATION = Regex("""^<\?xml\s[^>]*\?>""")
private val ENCODING = Regex("""encoding\s*=\s*(["'])(.*?)\1""")
