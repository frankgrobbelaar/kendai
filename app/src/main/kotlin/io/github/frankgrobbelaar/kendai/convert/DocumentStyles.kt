package io.github.frankgrobbelaar.kendai.convert

import org.jsoup.nodes.DataNode
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

/**
 * A web page's styles, as far as a book can take them without fetching anything: a picture, a font
 * or another style sheet, from the web or the device. Each is checked as it will be read, and
 * written as it was checked: an escape counts as the character it stands for, as `\75 rl(` is
 * `url(` to CSS, after the line breaks around it are read as CSS, or XML, reads them.
 */
internal object DocumentStyles {
    /**
     * The style sheets in [page]'s `<style>` elements, for the book's, as CSS reads them ([read]):
     * one for print alone, or not in CSS, or in a template, which a browser never applies, is left
     * out, and one for other media is kept for them, in `@media`. `@import` rules go, and each
     * `url()` but a place in the page, or a `data:` picture of a kind that only shows itself
     * ([isRasterData]), becomes `none`; a sheet that would still fetch something, as through
     * escapes, goes whole.
     */
    fun of(page: Document): String =
        page
            .select("style")
            .filter { it.closest("template") == null }
            .mapNotNull(::sheetOf)
            .joinToString("\n")

    /**
     * [value], a style attribute's or a drawing's paint, as the book's XHTML has it read: its line
     * breaks and tabs as spaces, as XML reads them, and without the characters XML refuses, which
     * are left out as it's written. Null if it would fetch anything read that way.
     */
    fun inAttribute(value: String): String? =
        value.replace(XML_SPACE, " ").replace(XML_REFUSED, "").takeUnless(::fetches)

    /**
     * [css] as CSS reads it before anything else: a line break written any way as a line feed, and
     * NUL and halves of a character, alone, as the replacement character.
     */
    private fun read(css: String): String =
        css.replace(CSS_BREAK, "\n").replace(CSS_REPLACED, REPLACEMENT)

    /**
     * Whether [css], a style attribute's or a sheet, would fetch anything. Each `url(` in it is
     * judged on its own, wherever it is: one in a string or a comment can't be told from one that
     * isn't without reading the CSS as a browser does, so a sheet with one in a string goes too.
     */
    private fun fetches(css: String): Boolean {
        val read = unescaped(css).lowercase()
        if (FETCHING.containsMatchIn(read)) return true
        var url = read.indexOf(URL_START)
        while (url >= 0) {
            if (!isLocal(read, url + URL_START.length)) return true
            url = read.indexOf(URL_START, url + URL_START.length)
        }
        return false
    }

    private fun sheetOf(style: Element): String? {
        val media = read(style.attr("media")).trim()
        if (!isCss(style.attr("type")) || !isShown(media)) return null
        val css = read(sheetIn(style))
        val local =
            URL.replace(IMPORT.replace(css, "")) {
                if (isLocal(it.value, URL_START.length)) it.value else "none"
            }
        val sheet = if (media.isEmpty()) local else "@media $media {\n$local\n}"
        return sheet.takeUnless(::fetches)
    }

    /**
     * The sheet [style] holds: an HTML style element's, as it's written, or a drawing's text and
     * CDATA, as XML reads them. A comment in a drawing's sheet is XML's, and no part of the sheet.
     */
    private fun sheetIn(style: Element): String =
        style.childNodes().joinToString("") {
            when (it) {
                is DataNode -> it.wholeData
                // CDATA too, which jsoup reads as text.
                is TextNode -> it.wholeText
                else -> ""
            }
        }

    /** Whether a `<style>` of [type] is CSS, as one that doesn't say is. */
    private fun isCss(type: String): Boolean =
        type.isBlank() || type.trim().equals("text/css", ignoreCase = true)

    /**
     * Whether a sheet for [media] is for the screen: for any media but print alone, written as
     * plain media queries, since anything else in them could be CSS of its own once it's in
     * `@media`.
     */
    private fun isShown(media: String): Boolean =
        MEDIA_QUERIES.matches(media) &&
            !media.split(',').all {
                it.trim().lowercase().removePrefix("only ").startsWith("print")
            }

    /** [css] with each escape read as the character it stands for, as CSS reads them. */
    private fun unescaped(css: String): String =
        ESCAPE.replace(css) { match ->
            val (hex, character) = match.destructured
            if (hex.isEmpty()) character else characterAt(hex.toInt(HEX))
        }

    /** The character at [code], or the replacement character, as in CSS, where there's none. */
    private fun characterAt(code: Int): String =
        if (code == 0 || code > Character.MAX_CODE_POINT || code in SURROGATES) REPLACEMENT
        else String(Character.toChars(code))

    /**
     * Whether the `url()` whose target starts at [start] in [css], after what CSS reads as spaces
     * and a quote, points at a place in the page, or holds its picture itself, of a kind that only
     * shows itself.
     */
    private fun isLocal(css: String, start: Int): Boolean {
        var at = start
        while (at < css.length && css[at] in CSS_SPACES) at++
        if (at < css.length && (css[at] == '"' || css[at] == '\'')) at++
        return css.startsWith("#", at) ||
            isRasterData(css.substring(at, minOf(css.length, at + RASTER_DATA_START)))
    }

    private const val HEX = 16
    private const val REPLACEMENT = "\uFFFD"
    private const val URL_START = "url("

    /** What CSS reads as spaces: a space, a tab, a line feed, a carriage return and a form feed. */
    private const val CSS_SPACES = " \t\n\r\u000C"

    /** As much of a `data:` URL as says whether it's a picture that only shows itself. */
    private const val RASTER_DATA_START = 32

    /** What XML reads as a space in an attribute: a line break, written any way, or a tab. */
    private val XML_SPACE = Regex("""\r\n?|[\t\n]""")

    /** The characters XML refuses: most control characters, two others, and halves alone. */
    private val XML_REFUSED =
        Regex("""[\x{0}-\x{8}\x{B}\x{C}\x{E}-\x{1F}\x{FFFE}\x{FFFF}\x{D800}-\x{DFFF}]""")

    /** What CSS reads as a line feed: a line break, written any way, or a form feed. */
    private val CSS_BREAK = Regex("""\r\n?|\f""")

    /** What CSS reads as the replacement character: NUL, and halves of a character alone. */
    private val CSS_REPLACED = Regex("""[\x{0}\x{D800}-\x{DFFF}]""")
    private val SURROGATES = Char.MIN_SURROGATE.code..Char.MAX_SURROGATE.code

    /** An escape: up to six hex digits and a space after them, or any other character. */
    private val ESCAPE = Regex("""\\(?:([0-9a-fA-F]{1,6})[ \t\n\r\f]?|([^\n\r\f0-9a-fA-F]))""")

    /**
     * A `url()`, quoted or not, closed or not, as CSS mostly reads one, for making one that would
     * fetch `none`; [fetches] then catches what this misreads.
     */
    private val URL =
        Regex(
            """url\([ \t\n\r\f]*(?:"[^"]*"|'[^']*'|[^)"']*)[ \t\n\r\f]*\)?""",
            RegexOption.IGNORE_CASE,
        )

    /** An `@import` rule, to its semicolon, past any in its quotes. */
    private val IMPORT =
        Regex("""@import(?:[^;"']++|"[^"]*+"|'[^']*+')*+;?""", RegexOption.IGNORE_CASE)

    /**
     * The other ways CSS fetches, as read in lower case: pictures from lists of them or from
     * strings, imports, and Internet Explorer's and old Firefox's code in styles.
     */
    private val FETCHING =
        Regex(
            """image-set\(|image\(|src\(|expression\(|@import|-moz-binding|(?<![\w-])behavior\s*:"""
        )

    /** Media queries with nothing in them but names, numbers and comparisons. */
    private val MEDIA_QUERIES = Regex("""[\w\s,():.<>=/-]*""")
}
