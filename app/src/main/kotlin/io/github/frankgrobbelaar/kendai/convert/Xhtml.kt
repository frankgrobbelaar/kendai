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
    /** Whether [parts] make well-formed XHTML in the page an EPUB packs them in. */
    fun isWellFormed(parts: PageParts): Boolean {
        val page =
            """<html xmlns="http://www.w3.org/1999/xhtml" """ +
                """xmlns:epub="http://www.idpf.org/2007/ops"><head>${parts.head}</head>""" +
                "<body ${parts.bodyAttributes}>${parts.body}</body></html>"
        val parser = bookXmlParser().apply { setInput(StringReader(page)) }
        return try {
            var event = parser.next()
            while (event != XmlPullParser.END_DOCUMENT) event = parser.next()
            true
        } catch (_: XmlPullParserException) {
            false
        } catch (_: IOException) {
            false
        } catch (_: RuntimeException) {
            // What Android's parser throws for an attribute's namespace prefix nobody declared,
            // such as Word's v:shapes.
            false
        }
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
     * [markup] without the characters XML refuses, written as they are or as references, such as a
     * form feed: a reader shows nothing of a page that holds one.
     */
    fun withoutRefused(markup: String): String =
        CHARACTER_REFERENCE.replace(markup.filter { it.isAllowedInXml() }) { match ->
            val (hex, decimal) = match.destructured
            val code = if (hex.isEmpty()) decimal.toIntOrNull() else hex.toIntOrNull(HEX)
            if (code != null && isAllowedInXml(code)) match.value else ""
        }

    private fun isAllowedInXml(code: Int): Boolean =
        Character.isValidCodePoint(code) &&
            code !in Char.MIN_SURROGATE.code..Char.MAX_SURROGATE.code &&
            (code > Char.MAX_VALUE.code || code.toChar().isAllowedInXml())

    /**
     * [markup] written as an HTML parser has to see it to read it as XML meant: an empty element
     * written the XML way, such as `<a id="x"/>`, opened and closed, as HTML would take everything
     * after it to be inside it; and `<br></br>` one line break, not two. The elements HTML knows to
     * be empty stay as they are.
     */
    fun asHtml(markup: String): String =
        SELF_CLOSED.replace(markup) { match ->
                val name = match.groupValues[1]
                if (name.lowercase() in EMPTY) match.value
                else "<$name${match.groupValues[2]}></$name>"
            }
            .replace(CLOSED_BREAK, "<br/>")

    private const val HEX = 16
    private val CHARACTER_REFERENCE = Regex("&#(?:[xX]([0-9a-fA-F]+)|([0-9]+));")
    /**
     * An element written empty the XML way, its attributes and the spaces after them taken whole,
     * as one run, so a tag with a great many spaces in it takes no longer to read than it is long.
     */
    private val SELF_CLOSED = Regex("""<([A-Za-z][\w:.-]*)(\s[^<>]*)?/>""")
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
