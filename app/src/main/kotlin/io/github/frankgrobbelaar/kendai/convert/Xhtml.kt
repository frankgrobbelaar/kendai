package io.github.frankgrobbelaar.kendai.convert

import io.github.frankgrobbelaar.kendai.library.bookXmlParser
import java.io.IOException
import java.io.StringReader
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Entities
import org.jsoup.parser.ParseSettings
import org.jsoup.parser.Parser
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserException

/** A page's parts as a [Chapter] takes them: its head, its body's attributes and its body. */
internal class PageParts(val head: String, val bodyAttributes: String, val body: String) {
    /** These parts with XLink's prefix declared, if the body uses it without saying what it is. */
    fun withPrefixes(): PageParts {
        val declared = "xmlns:xlink" in bodyAttributes
        if (declared || "xlink:" !in body) return this
        return PageParts(head, "$bodyAttributes $XLINK".trim(), body)
    }

    private companion object {
        const val XLINK = """xmlns:xlink="http://www.w3.org/1999/xlink""""
    }
}

/**
 * Making sure a chapter is XHTML a reader can show: an EPUB's pages are XML, which a browser gives
 * up on at the first mistake, where HTML lets mistakes pass.
 */
internal object Xhtml {
    /**
     * Whether [parts] make well-formed XHTML in the page an EPUB packs them in, telling [tick] as
     * it reads it ([isXml]).
     */
    fun isWellFormed(parts: PageParts, tick: () -> Unit = {}): Boolean =
        isXml(
            """<html xmlns="http://www.w3.org/1999/xhtml" """ +
                """xmlns:epub="http://www.idpf.org/2007/ops"><head>${parts.head}</head>""" +
                "<body ${parts.bodyAttributes}>${parts.body}</body></html>",
            tick,
        )

    /**
     * Whether [xml] is well-formed XML, as a reader's parser reads it, telling [tick] every ten
     * thousand of its parts it reads, so reading a big page can be stopped as it goes.
     */
    fun isXml(xml: String, tick: () -> Unit = {}): Boolean {
        val parser = bookXmlParser().apply { setInput(StringReader(xml)) }
        var read = 0
        while (true) {
            when (nextIn(parser)) {
                null -> return false
                XmlPullParser.END_DOCUMENT -> return true
                else -> if (++read % TICK_EVERY == 0) tick()
            }
        }
    }

    /** What [parser] reads next, or null if it isn't well-formed XML. */
    private fun nextIn(parser: XmlPullParser): Int? =
        try {
            parser.next()
        } catch (_: XmlPullParserException) {
            null
        } catch (_: IOException) {
            null
        } catch (_: RuntimeException) {
            // What Android's parser throws for an attribute's namespace prefix nobody declared,
            // such as Word's v:shapes.
            null
        }

    /**
     * [html] read as a browser reads HTML and written back as XHTML, keeping the elements of its
     * head that [keep] says to. Tag names are made lower case, as HTML's are; attributes keep
     * theirs, as SVG's need to.
     */
    fun repaired(html: String, keep: (Element) -> Boolean): PageParts {
        val document =
            Jsoup.parse(asHtml(html), "", Parser.htmlParser().settings(ParseSettings(false, true)))
        document
            .outputSettings()
            .syntax(Document.OutputSettings.Syntax.xml)
            .escapeMode(Entities.EscapeMode.xhtml)
            .charset(Charsets.UTF_8)
            .prettyPrint(false)
        val head = document.head().children().filter(keep).joinToString("") { it.outerHtml() }
        val body = document.body()
        val repaired = PageParts(head, body.attributes().html().trim(), body.html()).withPrefixes()
        // What still isn't XML is let go of as markup and kept as words.
        return if (isWellFormed(repaired)) repaired
        else PageParts("", "", "<p>${escape(body.text())}</p>")
    }

    /**
     * The style sheets in [xml], each as a reader's parser reads it, or null if [xml] isn't
     * well-formed XML; telling [tick] as it reads it, as [isXml] does.
     */
    fun sheetsIn(xml: String, tick: () -> Unit = {}): List<String>? {
        val parser = bookXmlParser().apply { setInput(StringReader(xml)) }
        val sheets = mutableListOf<String>()
        var sheet: StringBuilder? = null
        var read = 0
        while (true) {
            when (nextIn(parser)) {
                null -> return null
                XmlPullParser.END_DOCUMENT -> return sheets
                XmlPullParser.START_TAG -> if (parser.name == "style") sheet = StringBuilder()
                XmlPullParser.TEXT -> sheet?.append(parser.text)
                XmlPullParser.END_TAG ->
                    if (parser.name == "style" && sheet != null) {
                        sheets += sheet.toString()
                        sheet = null
                    }
            }
            if (++read % TICK_EVERY == 0) tick()
        }
    }

    /**
     * [markup] without the characters XML refuses, written as they are or as references, such as a
     * form feed: a reader shows nothing of a page that holds one. Tells [tick] as it reads a big
     * one.
     */
    fun withoutRefused(markup: String, tick: () -> Unit = {}): String {
        val allowed =
            if (markup.all { it.isAllowedInXml() }) markup
            else markup.filter { it.isAllowedInXml() }
        tick()
        return CHARACTER_REFERENCE.replaceIn(allowed, tick) { reference ->
            val hex = reference[1]
            val code = if (hex.isEmpty()) reference[2].toIntOrNull() else hex.toIntOrNull(HEX)
            if (code != null && isAllowedInXml(code)) reference.value else ""
        }
    }

    private fun isAllowedInXml(code: Int): Boolean =
        Character.isValidCodePoint(code) &&
            code !in Char.MIN_SURROGATE.code..Char.MAX_SURROGATE.code &&
            (code > Char.MAX_VALUE.code || code.toChar().isAllowedInXml())

    /**
     * [markup] written as an HTML parser has to see it to read it as XML meant: an empty element
     * written the XML way, such as `<a id="x"/>`, opened and closed, as HTML would take everything
     * after it to be inside it; `<br></br>` one line break, not two; and CDATA as the words it
     * holds ([withCdataAsText]). The elements HTML knows to be empty stay as they are. Tells [tick]
     * as it reads a big one.
     */
    fun asHtml(markup: String, tick: () -> Unit = {}): String {
        val opened =
            SELF_CLOSED.replaceIn(withCdataAsText(markup), tick) { tag ->
                val name = tag[1]
                if (name.lowercase() in EMPTY) tag.value else "<$name${tag[2]}></$name>"
            }
        return CLOSED_BREAK.replaceIn(opened, tick) { "<br/>" }
    }

    /**
     * [markup] with each CDATA section in it written as the words it holds, as XML reads one, where
     * HTML would take it for a comment; but not in a comment, or in a style sheet or a script,
     * which HTML reads as they're written, so CSS's comments still hide the CDATA's marks. One that
     * isn't closed is left as it is.
     */
    private fun withCdataAsText(markup: String): String {
        if (CDATA_START !in markup) return markup
        val written = StringBuilder(markup.length)
        var copied = 0
        var at = markup.indexOf('<')
        while (at >= 0) {
            val next =
                when {
                    markup.startsWith(CDATA_START, at) -> {
                        val end = markup.indexOf(CDATA_END, at)
                        if (end < 0) break
                        written.append(markup, copied, at)
                        written.append(escape(markup.substring(at + CDATA_START.length, end)))
                        copied = end + CDATA_END.length
                        copied
                    }
                    markup.startsWith(COMMENT_START, at) -> after(markup, COMMENT_END, at)
                    else ->
                        RAW_TEXT.firstOrNull { isStartTag(markup, at, it) }
                            ?.let { markup.indexOf("</$it", at, ignoreCase = true) }
                            ?.let { if (it < 0) markup.length else it } ?: (at + 1)
                }
            at = markup.indexOf('<', next)
        }
        return written.append(markup, copied, markup.length).toString()
    }

    /**
     * Where [markup] goes on after the first [end] in it past [from], or its end if there's none.
     */
    private fun after(markup: String, end: String, from: Int): Int {
        val found = markup.indexOf(end, from)
        return if (found < 0) markup.length else found + end.length
    }

    /** Whether a start tag of the element [name] is at [at] in [markup], in any case. */
    private fun isStartTag(markup: String, at: Int, name: String): Boolean {
        val after = at + 1 + name.length
        return markup.regionMatches(at + 1, name, 0, name.length, ignoreCase = true) &&
            (after == markup.length || markup[after].isWhitespace() || markup[after] in "/>")
    }

    private const val HEX = 16

    /** How many parts of a page are read between ticks, so its reading can be stopped. */
    private const val TICK_EVERY = 10_000
    private const val CDATA_START = "<![CDATA["
    private const val CDATA_END = "]]>"
    private const val COMMENT_START = "<!--"
    private const val COMMENT_END = "-->"

    /** The elements HTML reads the markup in as it's written. */
    private val RAW_TEXT = listOf("style", "script")
    private val CHARACTER_REFERENCE = Regex("&#(?:[xX]([0-9a-fA-F]+)|([0-9]+));")

    /**
     * An element written empty the XML way. Its attributes are taken whole, each quoted value in
     * one run, so a value can hold `/>`; and each run is taken once, so a tag with a great many
     * spaces in it takes no longer to read than it is long. A quoted value stops at a `<`, which
     * XML's can't hold, so one never closed doesn't run on through the page.
     */
    private val SELF_CLOSED =
        Regex("""<([A-Za-z][\w:.-]*+)(\s(?:[^<>"'/]++|"[^"<]*+"|'[^'<]*+'|/(?!>))*+)?/>""")
    private val CLOSED_BREAK = Regex("""<br\b[^<>]*?/?>\s*</br\s*>""", RegexOption.IGNORE_CASE)
    private val EMPTY =
        setOf(
            "area",
            "base",
            "br",
            "col",
            "embed",
            "hr",
            "img",
            "input",
            "link",
            "meta",
            "param",
            "source",
            "track",
            "wbr",
        )
}
