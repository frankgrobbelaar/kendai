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
 * the characters XML refuses, as a drawing's are written. A big sheet is read in steps, each
 * telling a tick, so Cancel holds.
 */
internal object DocumentStyles {
    /**
     * The style sheets in [page]'s `<style>` elements, after [before], for the book's, as CSS reads
     * them ([read]): one for print alone, or not in CSS, or in a template, which a browser never
     * applies, is left out, and one for other media is kept for them, in `@media`. `@import` rules
     * go, and each `url()` but a place in the page, or a `data:` picture of a kind that only shows
     * itself ([isRasterData]), becomes `none`; a sheet that would still fetch something, as through
     * escapes, goes whole. Each ends where it's written ([sealed]), so it can't run into the next;
     * and the whole is checked as it's written, keeping only [before] if it would fetch anything.
     */
    fun of(page: Document, before: String = "", tick: () -> Unit = {}): String {
        val sheets =
            page
                .select("style")
                .filter { it.closest("template") == null }
                .mapNotNull { sheetOf(it, tick) }
        if (sheets.isEmpty()) return before
        val all = buildString {
            append(before)
            sheets.forEach(::append)
        }
        return if (fetches(all, tick)) before else all
    }

    /**
     * [value], a style attribute's or a drawing's paint, as the book's XHTML has it read: its line
     * breaks and tabs as spaces, as XML reads them, and without the characters XML refuses, which
     * are left out as it's written. Null if it would fetch anything read that way.
     */
    fun inAttribute(value: String, tick: () -> Unit = {}): String? =
        XML_SPACE.replace(TickingText(value, tick), " ").replace(XML_REFUSED, "").takeUnless {
            fetches(it, tick)
        }

    /**
     * Whether [css], a style attribute's or a sheet, would fetch anything. Each `url(` in it is
     * judged on its own, wherever it is: one in a string or a comment can't be told from one that
     * isn't without reading the CSS as a browser does, so a sheet with one in a string goes too.
     */
    fun fetches(css: String, tick: () -> Unit = {}): Boolean {
        val read = unescaped(css, tick).lowercase()
        if (FETCHING.containsMatchIn(TickingText(read, tick))) return true
        var url = read.indexOf(URL_START)
        while (url >= 0) {
            if (!isLocal(read, url + URL_START.length)) return true
            url = read.indexOf(URL_START, url + URL_START.length)
        }
        return false
    }

    /**
     * [css] as CSS reads it before anything else: without the characters XML refuses, which a
     * drawing's sheet is written without, a line break written any way as a line feed, and NUL and
     * halves of a character, alone, as the replacement character.
     */
    private fun read(css: String, tick: () -> Unit): String {
        val kept = XML_KEPT.replace(TickingText(css, tick), "")
        return CSS_REPLACED.replace(
            TickingText(CSS_BREAK.replace(TickingText(kept, tick), "\n"), tick),
            REPLACEMENT,
        )
    }

    private fun sheetOf(style: Element, tick: () -> Unit): String? {
        val media = read(style.attr("media"), tick).trim()
        if (!isCss(style.attr("type")) || !isShown(media)) return null
        val css = read(sheetIn(style), tick)
        val imported = IMPORT.replace(TickingText(css, tick), "")
        val local =
            URL.replace(TickingText(imported, tick)) {
                if (isLocal(it.value, URL_START.length)) it.value else "none"
            }
        val sheet =
            if (media.isEmpty()) sealed(local, tick)
            else sealed("@media $media {\n${sealed(local, tick)}}", tick)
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

    /**
     * [css] ended where it's written, so what's written after it is read on its own: an escape at
     * its end takes a space, and no more, as `\75` would take the line break before `rl(` and make
     * `url(`; and an unclosed comment, string, `url()` or block is closed, then any rule left open
     * is given an empty block, so none of them takes in what comes next.
     */
    private fun sealed(css: String, tick: () -> Unit): String {
        val reader = SheetReader(css)
        var ticked = 0
        while (reader.at < css.length) {
            if (reader.at - ticked >= TICK_CHARS) {
                ticked = reader.at
                tick()
            }
            reader.step()
        }
        return css + reader.end()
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
        ESCAPE.replace(TickingText(css, tick)) { match ->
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

    /**
     * The characters XML refuses but those CSS reads as others ([CSS_BREAK], [CSS_REPLACED]): a
     * form feed, a line break to CSS, and NUL and halves of a character, the replacement character.
     */
    private val XML_KEPT = Regex("""[\x{1}-\x{8}\x{B}\x{E}-\x{1F}\x{FFFE}\x{FFFF}]""")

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

    /**
     * A style sheet, [css], read as far as [at], as CSS reads one: what that's inside, if anything,
     * and the blocks, arguments and attribute selectors open there.
     */
    private class SheetReader(private val css: String) {
        var at = 0
            private set

        /** What [at] is inside: a comment, a `url()` without quotes, or a string, by its quote. */
        private var inside: Char? = null
        private val open = ArrayDeque<Char>()

        /** Reads what's at [at], and the character an escape there takes. */
        fun step() {
            val c = css[at]
            when (inside) {
                null -> outside(c)
                COMMENT ->
                    if (css.startsWith("*/", at)) {
                        inside = null
                        at++
                    }
                UNQUOTED -> if (c == '\\') at++ else if (c == ')') inside = null
                // A string, which ends at its quote or the line's end.
                else -> if (c == '\\') at++ else if (c == inside || c == '\n') inside = null
            }
            at++
        }

        private fun outside(c: Char) {
            when {
                c == '\\' -> at++
                c == '"' || c == '\'' -> inside = c
                css.startsWith("/*", at) -> {
                    inside = COMMENT
                    at++
                }
                c in OPENING -> open.addLast(c)
                c in CLOSING ->
                    if (open.lastOrNull() == OPENING[CLOSING.indexOf(c)]) open.removeLast()
                css.startsWith(URL_START, at, ignoreCase = true) && !isNameAt(at - 1) -> url()
            }
        }

        /**
         * Reads a `url(` at [at]: a function's, if its target is quoted, or else one that goes on
         * to its `)`; [step] then reads the target.
         */
        private fun url() {
            at += URL_START.length
            while (at < css.length && css[at] in CSS_SPACES) at++
            if (at < css.length && (css[at] == '"' || css[at] == '\'')) open.addLast('(')
            else inside = UNQUOTED
            at--
        }

        /** Whether the character at [at] goes on a name, so a `url(` after it is a function's. */
        private fun isNameAt(at: Int): Boolean =
            at >= 0 && css[at].let { it.isLetterOrDigit() || it in NAME_MARKS || it >= NON_ASCII }

        /** What ends the sheet as far as it's been read, and anything left open in it. */
        fun end(): String = buildString {
            // An escape at the end takes this space, and no more.
            append(' ')
            when (inside) {
                null -> Unit
                COMMENT -> append("*/")
                UNQUOTED -> append(')')
                else -> append('\n')
            }
            append('\n')
            while (open.isNotEmpty()) append(CLOSING[OPENING.indexOf(open.removeLast())])
            append("\n{}\n")
        }

        private companion object {
            /** What a comment and a `url()` without quotes are told by. */
            const val COMMENT = '*'
            const val UNQUOTED = ')'

            /**
             * What opens a block, a function's arguments or an attribute selector, and closes it.
             */
            const val OPENING = "{(["
            const val CLOSING = "})]"

            /**
             * What goes on a name besides letters and digits: CSS takes any character from
             * [NON_ASCII] on, and a hyphen, an underscore and an escape's backslash.
             */
            const val NAME_MARKS = "-_\\"
            const val NON_ASCII = '\u0080'
        }
    }
}
