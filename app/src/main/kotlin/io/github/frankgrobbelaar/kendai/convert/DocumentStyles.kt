package io.github.frankgrobbelaar.kendai.convert

import org.jsoup.nodes.Document
import org.jsoup.nodes.Element

/**
 * A web page's styles, as far as a book can take them without fetching anything: a picture, a font
 * or another style sheet, from the web or the device. An escape counts as the character it stands
 * for, as `\75 rl(` is `url(` to CSS.
 */
internal object DocumentStyles {
    /**
     * The style sheets in [page]'s `<style>` elements, for the book's: one for print alone, or not
     * in CSS, or in a template, which a browser never applies, is left out, and one for other media
     * is kept for them, in `@media`. `@import` rules go, and each `url()` but a `data:` picture's
     * or a place in the page becomes `none`; a sheet that would still fetch something, as through
     * escapes, goes whole.
     */
    fun of(page: Document): String =
        page
            .select("style")
            .filter { it.closest("template") == null }
            .mapNotNull(::sheetOf)
            .joinToString("\n")

    /** Whether [css], a style attribute's or a sheet, would fetch anything. */
    fun fetches(css: String): Boolean {
        val read = unescaped(css).lowercase()
        return FETCHING.containsMatchIn(read) || URL.findAll(read).any { !it.isLocal() }
    }

    private fun sheetOf(style: Element): String? {
        val media = style.attr("media").trim()
        if (!isCss(style.attr("type")) || !isShown(media)) return null
        // HTML's style elements hold their sheets as data, and a drawing's as text.
        val css = style.data().ifEmpty { style.wholeText() }
        val local = URL.replace(IMPORT.replace(css, "")) { if (it.isLocal()) it.value else "none" }
        val sheet = if (media.isEmpty()) local else "@media $media {\n$local\n}"
        return sheet.takeUnless(::fetches)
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
        if (code == 0 || code > Character.MAX_CODE_POINT || code in SURROGATES) "\uFFFD"
        else String(Character.toChars(code))

    /** Whether this `url()` points at a place in the page, or holds its picture itself. */
    private fun MatchResult.isLocal(): Boolean {
        val target = value.substringAfter('(').trimStart().removePrefix("\"").removePrefix("'")
        return target.startsWith("#") || target.startsWith(DATA_PICTURE, ignoreCase = true)
    }

    private const val HEX = 16
    private val SURROGATES = Char.MIN_SURROGATE.code..Char.MAX_SURROGATE.code

    /** An escape: up to six hex digits and a space after them, or any other character. */
    private val ESCAPE = Regex("""\\(?:([0-9a-fA-F]{1,6})[ \t\n\r\f]?|([^\n\r\f0-9a-fA-F]))""")

    /** A `url()`, quoted or not, closed or not, as CSS reads one to the end of a sheet. */
    private val URL =
        Regex("""url\(\s*(?:"[^"]*"|'[^']*'|[^)"']*)\s*\)?""", RegexOption.IGNORE_CASE)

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
