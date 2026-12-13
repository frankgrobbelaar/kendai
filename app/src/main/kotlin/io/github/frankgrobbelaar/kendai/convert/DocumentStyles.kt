package io.github.frankgrobbelaar.kendai.convert

import org.jsoup.nodes.DataNode
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.TextNode

/**
 * A web page's styles, as far as a book can take them without fetching anything: a picture, a font
 * or another style sheet, from the web or the device. Each is checked as it will be read, and
 * written as it was checked: an escape counts as the character it stands for, as `\75 rl(` is
 * `url(` to CSS, after the line breaks around it are read as CSS, or XML, reads them, and without
 * the characters XML refuses, as a drawing's are written. Each pass over a sheet tells a tick as it
 * goes ([replaceIn]), so Cancel holds for a big one.
 */
internal object DocumentStyles {
    /**
     * The style sheets in [page]'s `<style>` elements, as CSS reads them ([read]), each to be a
     * file of its own, or a drawing's `<style>` of its own, so none can run into the next: one for
     * print alone, or not in CSS, or in a template, which a browser never applies, is left out, and
     * one for other media is kept for them, in `@media`. `@import` rules go, and each `url()` but a
     * place in the page, or a `data:` picture of a kind that only shows itself ([isRasterData]),
     * becomes `none`; a sheet that would still fetch something, as through escapes, goes whole.
     */
    fun of(page: Document, tick: () -> Unit = {}): List<String> =
        page
            .select("style")
            .filter { it.closest("template") == null }
            .mapNotNull { sheetOf(it, tick) }

    /**
     * [value], a style attribute's or a drawing's paint, as the book's XHTML has it read: its line
     * breaks and tabs as spaces, as XML reads them, and without the characters XML refuses, which
     * are left out as it's written. Null if it would fetch anything read that way.
     */
    fun inAttribute(value: String, tick: () -> Unit = {}): String? =
        XML_REFUSED.replaceIn(XML_SPACE.replaceIn(value, tick) { " " }, tick) { "" }
            .takeUnless { fetches(it, tick) }

    /**
     * Whether [css], a style attribute's or a sheet, would fetch anything. Each `url(` in it is
     * judged on its own, wherever it is: one in a string or a comment can't be told from one that
     * isn't without reading the CSS as a browser does, so a sheet with one in a string goes too.
     */
    fun fetches(css: String, tick: () -> Unit = {}): Boolean {
        val read = unescaped(css, tick).lowercase()
        // Each look through a big sheet tells a tick, so Cancel holds.
        val big = read.length >= TICK_CHARS
        return FETCHING.any { fetching ->
            if (big) tick()
            fetching in read
        } || hasBehavior(read) || hasFetchingUrl(read, tick)
    }

    /**
     * Whether [read], a sheet as CSS reads it, in lower case, has a `url(` that isn't [isLocal],
     * telling [tick] every [REPORT_EVERY] of them.
     */
    private fun hasFetchingUrl(read: String, tick: () -> Unit): Boolean {
        var url = read.indexOf(URL_START)
        var urls = 0
        while (url >= 0) {
            if (!isLocal(read, url + URL_START.length)) return true
            if (++urls % REPORT_EVERY == 0) tick()
            url = read.indexOf(URL_START, url + URL_START.length)
        }
        return false
    }

    /**
     * [css] as CSS reads it before anything else: without the characters XML refuses, which a
     * drawing's sheet is written without, then a line break written any way as a line feed, and NUL
     * and halves of a character, alone, as the replacement character. It's read a character at a
     * time, which is quick over megabytes where a regular expression without a match isn't, telling
     * [tick] as it goes.
     */
    private fun read(css: String, tick: () -> Unit): String =
        asCssReads(withoutXmlKept(css, tick), tick)

    /** [css] without the characters [isXmlKept], telling [tick] every [TICK_CHARS] of them. */
    private fun withoutXmlKept(css: String, tick: () -> Unit): String {
        val kept = StringBuilder(css.length)
        for (at in css.indices) {
            if (at % TICK_CHARS == TICK_CHARS - 1) tick()
            if (!isXmlKept(css[at])) kept.append(css[at])
        }
        return kept.toString()
    }

    /**
     * [kept] with its line breaks as line feeds, and NUL and halves of a character alone as the
     * replacement character, telling [tick] every [TICK_CHARS] characters.
     */
    private fun asCssReads(kept: String, tick: () -> Unit): String {
        val read = StringBuilder(kept.length)
        var at = 0
        var ticked = 0
        while (at < kept.length) {
            if (at - ticked >= TICK_CHARS) {
                ticked = at
                tick()
            }
            val c = kept[at++]
            when {
                c == '\r' -> {
                    read.append('\n')
                    if (at < kept.length && kept[at] == '\n') at++
                }
                c == '\u000C' -> read.append('\n')
                c.isHighSurrogate() && at < kept.length && kept[at].isLowSurrogate() ->
                    read.append(c).append(kept[at++])
                c == '\u0000' || c.isSurrogate() -> read.append(REPLACEMENT)
                else -> read.append(c)
            }
        }
        return read.toString()
    }

    /**
     * Whether XML refuses [c] where CSS doesn't read it as another: most control characters, but
     * not a form feed, a line break to CSS, or NUL, the replacement character, and two others.
     */
    private fun isXmlKept(c: Char): Boolean =
        when (c) {
            in '\u0001'..'\u0008',
            '\u000B',
            in '\u000E'..'\u001F',
            '\uFFFE',
            '\uFFFF' -> true
            else -> false
        }

    /** The sheet [style] holds, as [of] keeps it, or null if it keeps nothing of it. */
    private fun sheetOf(style: Element, tick: () -> Unit): String? {
        val media = read(style.attr("media"), tick).trim()
        if (!isCss(style.attr("type")) || !isShown(media)) return null
        val css = read(sheetIn(style), tick)
        // Most sheets have no `@`, which is quick to tell, where a regular expression isn't. The
        // `@charset` rules go once the imports have, as those can come before them.
        val bare =
            if ('@' in css) IMPORT.replaceIn(css, tick) { "" }.replaceFirst(CHARSETS, "") else css
        val local =
            URL.replaceIn(bare, tick) {
                if (isLocal(it.value, URL_START.length)) it.value else "none"
            }
        if (local.isBlank()) return null
        val sheet = if (media.isEmpty()) local else "@media $media {\n$local\n}"
        return sheet.takeUnless { fetches(it, tick) }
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
    private fun unescaped(css: String, tick: () -> Unit): String =
        ESCAPE.replaceIn(css, tick) { escape ->
            val hex = escape[1]
            if (hex.isEmpty()) escape[2] else characterAt(hex.toInt(HEX))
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

    /**
     * The `@charset` rules a sheet starts with, after any spaces: CSS drops them, but at the start
     * of a file of its own, as each sheet is written, one would have a browser read the whole file,
     * which is UTF-8, in the encoding it names.
     */
    private val CHARSETS =
        Regex("""^(?:\s*+@charset\s*+(?:"[^"]*+"|'[^']*+')\s*+;)++""", RegexOption.IGNORE_CASE)

    /** An `@import` rule, to its semicolon, past any in its quotes. */
    private val IMPORT =
        Regex("""@import(?:[^;"']++|"[^"]*+"|'[^']*+')*+;?""", RegexOption.IGNORE_CASE)

    /**
     * The other ways CSS fetches, as read in lower case: pictures from lists of them or from
     * strings, imports, and old Firefox's code in styles; and Internet Explorer's ([hasBehavior]).
     * Each is looked for with `indexOf`, which is quick over megabytes where a regular expression
     * that tries them all at every character isn't.
     */
    private val FETCHING =
        listOf("image-set(", "image(", "src(", "expression(", "@import", "-moz-binding")

    /**
     * Whether [read], a sheet as CSS reads it, in lower case, has Internet Explorer's `behavior:`
     * property, after anything but a letter, digit, `_` or `-` of ASCII, spaces as a regular
     * expression's `\s` reads them before its colon.
     */
    private fun hasBehavior(read: String): Boolean {
        var at = read.indexOf(BEHAVIOR)
        while (at >= 0) {
            val before = read.getOrNull(at - 1)
            if (before == null || !isWordOrHyphen(before)) {
                var after = at + BEHAVIOR.length
                while (after < read.length && read[after] in REGEX_SPACES) after++
                if (read.getOrNull(after) == ':') return true
            }
            at = read.indexOf(BEHAVIOR, at + 1)
        }
        return false
    }

    /** Whether [c] is a letter, digit or `_` of ASCII, in lower case, or `-`. */
    private fun isWordOrHyphen(c: Char): Boolean = c in 'a'..'z' || c in '0'..'9' || c in "_-"

    private const val BEHAVIOR = "behavior"

    /** What a regular expression's `\s` reads as a space. */
    private const val REGEX_SPACES = " \t\n\u000B\u000C\r"

    /** Media queries with nothing in them but names, numbers and comparisons. */
    private val MEDIA_QUERIES = Regex("""[\w\s,():.<>=/-]*""")
}
