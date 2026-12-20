package io.github.frankgrobbelaar.kendai.convert

import java.util.IdentityHashMap
import kotlin.math.roundToInt
import org.jsoup.nodes.Element
import org.jsoup.select.Evaluator
import org.jsoup.select.Selector

/**
 * How far CSS's own style sheet indents a list or a quote, 40 pixels, in ems; a MOBI indents them
 * about as far by itself.
 */
internal const val CSS_INDENT = 2.5f

/**
 * HTML's font sizes 1 to 7 as browsers show them, in pixels of the 16 CSS starts with: what a
 * `<font size>` says, and the sizes a MOBI's `font` tags are chosen among.
 */
private val FONT_PIXELS = intArrayOf(10, 13, 16, 18, 24, 32, 48)

/**
 * What a chapter's CSS says of its elements, as far as a MOBI can show it ([MobiStyle]). It follows
 * the rules whose selectors are CSS's own and pick elements ([MobiSheet]: `p.note`, `div.letter p`,
 * `ol > li`, `p + p`, `li:first-child`, `[lang]`, `h1, h2`), weighed and ordered as CSS weighs and
 * orders them, and each element's own `style`. A pseudo-element, such as `::first-line`, a state,
 * such as `:hover`, and at-rules such as `@media` are passed over, but for `@media amzn-mobi`,
 * whose rules a Kindle reading a MOBI follows. HTML's own attributes and tags for a look count as
 * the CSS they stand for, below any of the book's rules, as CSS has them; books made from MOBIs are
 * full of them. [onStyled] is told of each element as it's styled, so a long chapter can be stopped
 * part-way.
 */
internal class MobiStyles(
    private val sheets: List<MobiSheet>,
    private val onStyled: () -> Unit = {},
) {
    private val styles = IdentityHashMap<Element, MobiStyle>()

    /** How [element] looks: what its tag and CSS say, over what it takes from its parent. */
    fun of(element: Element): MobiStyle =
        styles.getOrPut(element) {
            onStyled()
            val outer = element.parent()?.let(::of) ?: MobiStyle()
            outer.inside(element.normalName(), declarationsOf(element), remOf(element))
        }

    /** The font size `rem` measures against in [element]: its page's `html`'s, or CSS's own. */
    private fun remOf(element: Element): Float =
        element.parents().lastOrNull { it.normalName() == "html" }?.let(::of)?.scale ?: 1f

    /** The declarations that apply to [element], by property, each the one CSS would pick. */
    private fun declarationsOf(element: Element): Map<String, String> {
        val chosen = mutableMapOf<String, Pair<Int, String>>()
        fun choose(declarations: List<MobiSheet.Declaration>, specificity: Int) {
            for (declaration in declarations) {
                val weight = specificity + if (declaration.important) IMPORTANT else 0
                // Later rules win over earlier ones of the same weight.
                if (weight >= (chosen[declaration.property]?.first ?: Int.MIN_VALUE)) {
                    chosen[declaration.property] = weight to declaration.value
                }
            }
        }
        choose(hintsOf(element), HINT)
        for (sheet in sheets) {
            for (rule in sheet.rules) {
                if (element.`is`(rule.selector)) choose(rule.declarations, rule.specificity)
            }
        }
        if (element.hasAttr("style")) {
            choose(MobiSheet.declarationsIn(element.attr("style")), OWN)
        }
        return chosen.mapValues { it.value.second }
    }

    /**
     * What HTML's own attributes and tags for a look say of [element], as the CSS they stand for:
     * `align` on a paragraph, a `div` or a heading, `<center>`, and the font sizes of `<font
     * size>`, `<big>` and `<small>`.
     */
    private fun hintsOf(element: Element): List<MobiSheet.Declaration> {
        val tag = element.normalName()
        val align = element.attr("align").trim().lowercase()
        val hints =
            listOfNotNull(
                ("text-align" to align).takeIf { tag in ALIGNED && align in ALIGNS },
                when (tag) {
                    "center" -> "text-align" to "center"
                    "big" -> "font-size" to "larger"
                    "small" -> "font-size" to "smaller"
                    "font" -> fontSizeOf(element.attr("size"))?.let { "font-size" to it }
                    else -> null
                },
            )
        return hints.map { (property, value) -> MobiSheet.Declaration(property, value, false) }
    }

    /**
     * A `font`'s [size] as CSS's font size, in pixels as browsers show it: 1 to 7, or as much more
     * or less than 3, the book's own, as `+1` or `-1` says; null if it's no number.
     */
    private fun fontSizeOf(size: String): String? {
        val text = size.trim()
        val number = text.removePrefix("+").toIntOrNull() ?: return null
        val relative = text.startsWith('+') || text.startsWith('-')
        val html = (if (relative) BOOK_SIZE + number else number).coerceIn(1, FONT_PIXELS.size)
        return "${FONT_PIXELS[html - 1]}px"
    }

    private companion object {
        /** Weights above any selector's: an element's own style, and `!important`. */
        const val OWN = 1_000_000
        const val IMPORTANT = 10_000_000

        /** HTML's own hints weigh less than any rule. */
        const val HINT = -1

        /** HTML's size for a book's own text. */
        const val BOOK_SIZE = 3
        val ALIGNED = setOf("p", "div", "h1", "h2", "h3", "h4", "h5", "h6")
        val ALIGNS = setOf("left", "center", "right", "justify")
    }
}

/**
 * A style sheet's rules, with only the selectors [MobiStyles] follows ([evaluatorOf]): CSS's own,
 * which jsoup reads as CSS does, and no longer than [LONGEST] letters. jsoup's own selectors, which
 * CSS doesn't have, such as `:matches()`, which runs a pattern over each element's text, and
 * `:has()`, which looks through every element inside one, are passed over, so a book's CSS can't
 * keep a conversion busy for ever; so are `:is()` and the like, which CSS has but jsoup reads its
 * own way.
 */
internal class MobiSheet(css: String) {
    class Rule(val selector: Evaluator, val specificity: Int, val declarations: List<Declaration>)

    class Declaration(val property: String, val value: String, val important: Boolean)

    val rules: List<Rule> = rulesIn(css)

    /**
     * The rules in [css], those in an `@media` block for Kindles reading MOBIs (`amzn-mobi`) among
     * them, in their places, as a Kindle reads them; other at-rules' blocks, as `@font-face` and
     * `@media` for other readers have, hold no rules for a MOBI's elements. Such a block inside
     * [MOST_NESTED] others, [depth] of them so far, is left out, as no book's is, so a stylesheet
     * nested over and over isn't read again at every depth.
     */
    private fun rulesIn(css: String, depth: Int = 0): List<Rule> =
        blocksOf(css).flatMap { (prelude, body) ->
            when {
                isForMobi(prelude) ->
                    if (depth < MOST_NESTED) rulesIn(body, depth + 1) else emptyList()
                prelude.startsWith("@") -> emptyList()
                else -> {
                    val declarations = declarationsIn(body)
                    prelude.split(',').mapNotNull { part ->
                        val selector = part.trim()
                        evaluatorOf(selector)?.let {
                            Rule(it, specificityOf(selector), declarations)
                        }
                    }
                }
            }
        }

    companion object {
        /** The declarations in [text], a rule's body or an element's `style`, shorthands spread. */
        fun declarationsIn(text: String): List<Declaration> =
            text.split(';').flatMap { declaration ->
                val property = declaration.substringBefore(':', "").trim().lowercase()
                val value = declaration.substringAfter(':', "").trim().lowercase()
                val important = IMPORTANT.containsMatchIn(value)
                val plain = IMPORTANT.replace(value, "").trim()
                if (property.isEmpty() || plain.isEmpty()) emptyList()
                else spread(property, plain).map { (name, it) -> Declaration(name, it, important) }
            }

        /**
         * A shorthand as the properties kendai reads that it sets, so that whichever declaration
         * CSS picks wins: margins and padding as their sides, and `list-style`, `text-decoration`,
         * `border`, `font-variant` and the older `page-break-before` and `-after` as the one of
         * each that matters. What a shorthand leaves out it sets as CSS starts: no lines or border,
         * a disc for a list, capitals as they are.
         */
        private fun spread(property: String, value: String): List<Pair<String, String>> {
            val values = value.split(SPACES)
            return when (property) {
                "margin",
                "padding" -> sides(property, values)
                "list-style" ->
                    listOf("list-style-type" to (values.firstOrNull(::isListType) ?: "disc"))
                "text-decoration" ->
                    listOf(
                        "text-decoration-line" to
                            values.filter { it in LINES }.joinToString(" ").ifEmpty { "none" }
                    )
                "border" ->
                    listOf("border-style" to (values.firstOrNull { it in BORDERS } ?: "none"))
                "font-variant" ->
                    listOf(
                        "font-variant-caps" to
                            if ("small-caps" in values) "small-caps" else "normal"
                    )
                "page-break-before",
                "page-break-after" ->
                    listOf(
                        property.removePrefix("page-") to if (value == "always") "page" else value
                    )
                else -> listOf(property to value)
            }
        }

        private fun isListType(value: String) = value !in LIST_PLACES && !value.startsWith("url(")

        /** One value for all four sides, two for top and bottom then the sides, and so on. */
        private fun sides(property: String, values: List<String>): List<Pair<String, String>> {
            val top = values[0]
            val right = values.getOrElse(1) { top }
            val bottom = values.getOrElse(2) { top }
            val left = values.getOrElse(3) { right }
            return listOf("top" to top, "right" to right, "bottom" to bottom, "left" to left).map {
                "$property-${it.first}" to it.second
            }
        }

        /** Whether [prelude] starts an `@media` block for Kindles reading MOBIs. */
        private fun isForMobi(prelude: String): Boolean {
            val media = prelude.lowercase()
            return media.startsWith("@media") &&
                media.removePrefix("@media").split(',').any { it.trim() == "amzn-mobi" }
        }

        /**
         * Each block of [css] at its top level, with what comes before its brace; comments go, as
         * do at-rules without a block, such as `@import`.
         */
        private fun blocksOf(css: String): List<Pair<String, String>> {
            val text = withoutComments(css.removePrefix("\uFEFF"))
            val blocks = mutableListOf<Pair<String, String>>()
            var start = 0
            while (true) {
                val open = text.indexOf('{', start)
                if (open < 0) break
                val close = closing(text, open)
                val prelude = text.substring(start, open).substringAfterLast(';').trim()
                blocks += prelude to text.substring(open + 1, close)
                start = close + 1
            }
            return blocks
        }

        /**
         * [css] without its comments, in one pass: one left open runs to the end, as CSS reads it.
         * A pattern that looks ahead for each comment's end would look through the rest of the
         * sheet again for each of many comments never closed, as a damaged book's can have.
         */
        private fun withoutComments(css: String): String {
            val text = StringBuilder(css.length)
            var start = 0
            while (true) {
                val open = css.indexOf("/*", start)
                if (open < 0) return text.append(css, start, css.length).toString()
                text.append(css, start, open)
                start = css.indexOf("*/", open + 2).takeIf { it >= 0 }?.plus(2) ?: break
            }
            return text.toString()
        }

        /** Where the brace that closes the one at [open] is, or the end of [text] if none does. */
        private fun closing(text: String, open: Int): Int {
            var depth = 0
            for (i in open until text.length) {
                when (text[i]) {
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return i
                    }
                }
            }
            return text.length
        }

        /**
         * What [selector] picks, as CSS reads it, or null if it isn't one of CSS's own that picks
         * elements on a page ([CSS_SELECTOR]): a pseudo-element, such as `::first-line` or
         * `:before`, a state, such as `:hover`, or anything else, jsoup's own included. A word in a
         * list (`~=`) and a language with its dialects (`|=`) are matched as CSS matches them, as a
         * pattern of kendai's own: jsoup's `~=` takes the book's.
         */
        private fun evaluatorOf(selector: String): Evaluator? {
            if (selector.length > LONGEST || !CSS_SELECTOR.matches(selector)) return null
            val words = WORDS.findAll(selector).toList()
            val patterns = words.map { patternOf(it) ?: return null }
            var read = selector
            for ((word, pattern) in words.zip(patterns).asReversed()) {
                read = read.replaceRange(word.range, pattern)
            }
            // jsoup reads an `an+b` only without spaces in it, as `2n+1`.
            read = NTH_ARGUMENT.replace(read) { it.value.replace(SPACES, "") }
            return try {
                Selector.evaluatorOf(read)
            } catch (_: Selector.SelectorParseException) {
                null
            } catch (_: IllegalArgumentException) {
                // A part left empty, which jsoup checks for as it reads.
                null
            }
        }

        /**
         * [word], an attribute selector with `~=` or `|=`, as jsoup's `~=` with a pattern of
         * kendai's own that does as CSS does; null if what it looks for isn't a word, which it
         * leaves out rather than take as a pattern.
         */
        private fun patternOf(word: MatchResult): String? {
            val (key, operator, quoted) = word.destructured
            val value = quoted.trim('"', '\'')
            if (!NAME.matches(value)) return null
            val pattern = if (operator == "~") """(?:^|\s)$value(?:\s|$)""" else "^$value(?:-|$)"
            return "[$key~=$pattern]"
        }

        /**
         * How much [selector] weighs, as CSS weighs it: ids above classes, attributes and
         * pseudo-classes, and those above element names; `:not` weighs as what it holds.
         */
        private fun specificityOf(selector: String): Int {
            val unquoted = QUOTED.replace(selector, "")
            val attributes = ATTRIBUTE.findAll(unquoted).count()
            val pseudo = PSEUDO.findAll(ATTRIBUTE.replace(unquoted, "")).count()
            val rest = PSEUDO.replace(ATTRIBUTE.replace(unquoted, ""), "").replace(":not(", "(")
            return rest.count { it == '#' } * ID +
                (rest.count { it == '.' } + attributes + pseudo) * CLASS +
                ELEMENT.findAll(rest).count()
        }

        private const val ID = 10_000
        private const val CLASS = 100

        /** How many `@media` blocks for MOBIs deep rules are followed: more than any book has. */
        private const val MOST_NESTED = 4

        /** The most letters a selector kendai follows has; real books' are far shorter. */
        private const val LONGEST = 256
        private const val IDENT = """-?(?:[_a-zA-Z]|[^\x00-\x7F])(?:[\w-]|[^\x00-\x7F])*"""
        private const val QUOTE = """"[^"\\\[\]\n]*"|'[^'\\\[\]\n]*'"""
        private const val ATTRIBUTE_SELECTOR =
            """\[\s*$IDENT\s*(?:[~|^$*]?=\s*(?:$IDENT|$QUOTE)\s*)?]"""

        /** An `an+b` in an `nth-` pseudo-class, as `2n+1`, `-n+3`, `odd` or `4`. */
        private const val NTH = """(?:odd|even|[+-]?\d*n(?:\s*[+-]\s*\d+)?|[+-]?\d+)"""
        private const val PSEUDO_CLASS =
            """:(?:(?:first|last|only)-(?:child|of-type)|root|empty|""" +
                """nth-(?:last-)?(?:child|of-type)\(\s*$NTH\s*\))"""
        private const val HASH = """#(?:[\w-]|[^\x00-\x7F])+"""
        private const val SIMPLE = """(?:$HASH|\.$IDENT|$ATTRIBUTE_SELECTOR|$PSEUDO_CLASS)"""
        private const val NEGATION = """:not\(\s*(?:(?:$IDENT|\*)$SIMPLE*|$SIMPLE+)\s*\)"""
        private const val COMPOUND =
            """(?:(?:$IDENT|\*)(?:$SIMPLE|$NEGATION)*|(?:$SIMPLE|$NEGATION)+)"""

        /**
         * A selector of CSS's own: element names, classes, ids, attributes, the pseudo-classes for
         * an element's place among its siblings, `:root`, `:empty` and `:not()` of those, joined by
         * CSS's combinators.
         */
        private val CSS_SELECTOR =
            Regex("""$COMPOUND(?:(?:\s*[>+~]\s*|\s+)$COMPOUND)*""", RegexOption.IGNORE_CASE)

        private val NTH_ARGUMENT =
            Regex("""(?<=-child\(|-of-type\()[^)]*""", RegexOption.IGNORE_CASE)

        /** An attribute selector looking for a word in a list, or a language and its dialects. */
        private val WORDS = Regex("""\[\s*($IDENT)\s*([~|])=\s*($IDENT|$QUOTE)\s*]""")
        private val NAME = Regex("""(?:[\w-]|[^\x00-\x7F])+""")
        private val IMPORTANT = Regex("""!\s*important$""")
        private val SPACES = Regex("""\s+""")
        private val LIST_PLACES = setOf("inside", "outside")
        private val LINES = setOf("none", "underline", "overline", "line-through", "blink")
        private val BORDERS =
            setOf(
                "none",
                "hidden",
                "dotted",
                "dashed",
                "solid",
                "double",
                "groove",
                "ridge",
                "inset",
                "outset",
            )
        private val QUOTED = Regex(""""[^"]*"|'[^']*'""")
        private val ATTRIBUTE = Regex("""\[[^\]]*]""")
        private val PSEUDO = Regex(""":(?!not\()[\w-]+(?:\([^)]*\))?""")
        private val ELEMENT = Regex("""(?:^|[\s>+~(])[a-zA-Z]""")
    }
}

/**
 * How an element looks in a MOBI, as its tag and CSS say: what it takes from the element it's in
 * ([bold] to [listStyle]), and what's its own alone (the rest). Lengths are in ems.
 */
internal data class MobiStyle(
    val bold: Boolean = false,
    val italic: Boolean = false,
    /** Lines under and through its text, which CSS draws under and through what's in it too. */
    val underline: Boolean = false,
    val strike: Boolean = false,
    /** Its font size, as a multiple of the size CSS starts from. */
    val scale: Float = 1f,
    /** Left, center, right or justify. */
    val align: String? = null,
    /** How far its first line is indented. */
    val indent: Float? = null,
    /**
     * Its list's markers, as CSS names them: `decimal`, `lower-roman` or `none`, say; null for
     * those CSS's own sheet gives a list.
     */
    val listStyle: String? = null,
    /** The space above and below it. */
    val above: Float? = null,
    val below: Float? = null,
    /**
     * Its left margin and padding: CSS's own for a list or a quote, unless the book's are given.
     */
    val marginLeft: Float = 0f,
    val paddingLeft: Float = 0f,
    val breakBefore: Boolean = false,
    val breakAfter: Boolean = false,
    /** A table cell's place in its row: top, middle or bottom. */
    val valign: String? = null,
    val border: Boolean = false,
    /** Its small letters shown as capitals, a size smaller, as small capitals are. */
    val smallCaps: Boolean = false,
    /** How CSS shows it, if it says: `none` leaves it out, and `block` makes it a block. */
    val display: String? = null,
) {
    /** The size of a `font` tag for this text: 1 to 7, 3 being the size CSS starts from. */
    val fontSize: Int
        get() = 1 + FONT_SIZES.count { scale >= it }

    /** An ordered list's numbers, as HTML's `type` says them: 1, a, A, i or I. */
    val numbers: String?
        get() = NUMBERS[listStyle]

    /**
     * How many `blockquote`s give its left margin, an em each, beyond the [own] indent its tag has
     * in a MOBI anyway.
     */
    fun levels(own: Float = 0f): Int =
        (marginLeft + paddingLeft - own).roundToInt().coerceIn(0, MAX_LEVELS)

    /**
     * The style of an element [tag] in this one, with the [declarations] CSS gives it, measuring
     * `rem` against [rem].
     */
    fun inside(tag: String, declarations: Map<String, String>, rem: Float): MobiStyle =
        MobiStyle(
                bold,
                italic,
                underline,
                strike,
                scale,
                align,
                indent,
                listStyle,
                smallCaps = smallCaps,
            )
            .byTag(tag)
            .withText(declarations, tag, rem)
            .withBox(declarations)

    /** Text in tags that show this, once tags are added for what [style] turns on. */
    fun showing(style: MobiStyle) =
        copy(
            bold = bold || style.bold,
            italic = italic || style.italic,
            underline = underline || style.underline,
            strike = strike || style.strike,
            scale = style.scale,
            smallCaps = style.smallCaps,
        )

    /**
     * This, in the element [tag], before its CSS: bold for `b`, and a list or a quote indented and
     * a list's own markers, as CSS's own sheet has them.
     */
    private fun byTag(tag: String) =
        when (tag) {
            in BOLD -> copy(bold = true)
            in ITALIC -> copy(italic = true)
            "ol",
            "ul" -> copy(paddingLeft = CSS_INDENT, listStyle = null)
            "blockquote" -> copy(marginLeft = CSS_INDENT)
            else -> this
        }

    /** What [d] says of the element [tag]'s text, which the elements in it take too. */
    private fun withText(d: Map<String, String>, tag: String, rem: Float): MobiStyle {
        val lines = d["text-decoration-line"]
        return copy(
            bold = d.read("font-weight", ::isBold) ?: bold,
            italic = d.read("font-style", ::isItalic) ?: italic,
            // What's in an element can't take away the lines CSS draws through the element.
            underline = underline || drawn(lines, "underline", byTag = tag in UNDERLINE),
            strike = strike || drawn(lines, "line-through", byTag = tag in STRIKE),
            scale = d["font-size"]?.let { scaleOf(it, scale, rem) } ?: scale,
            align = d.read("text-align", ALIGNMENTS::get) ?: align,
            indent = d.read("text-indent", ::emsOf) ?: indent,
            listStyle = d["list-style-type"] ?: listStyle,
            smallCaps = d.read("font-variant-caps", ::isSmallCaps) ?: smallCaps,
        )
    }

    /** What [d] says of the element alone: its margins, page breaks, cell and border. */
    private fun withBox(d: Map<String, String>) =
        copy(
            above = d.read("margin-top", ::emsOf) ?: above,
            below = d.read("margin-bottom", ::emsOf) ?: below,
            marginLeft = d.read("margin-left", ::emsOf) ?: marginLeft,
            paddingLeft = d.read("padding-left", ::emsOf) ?: paddingLeft,
            breakBefore = d["break-before"] in BREAKS,
            breakAfter = d["break-after"] in BREAKS,
            valign = d["vertical-align"]?.takeIf { it in VERTICAL },
            border = d.read("border-style", ::hasBorder) ?: false,
            display = d["display"],
        )

    private companion object {
        /**
         * Where each of HTML's font sizes 2 to 7 starts, as a multiple of CSS's starting size:
         * halfway from the size before.
         */
        val FONT_SIZES = FONT_PIXELS.toList().zipWithNext { a, b -> (a + b) / 2f / PER_PX }
        const val MAX_LEVELS = 10
        const val BOLD_WEIGHT = 600
        const val STEP = 1.2f
        const val PER_PX = 16f
        const val PER_PT = 12f
        const val PER_EX = 2f

        /** A percentage of the page's width, as a share of a line of some 40 ems. */
        const val PERCENT_PER_EM = 2.5f
        const val PERCENT = 100f
        val BOLD = setOf("b", "strong", "th", "h1", "h2", "h3", "h4", "h5", "h6")
        val ITALIC = setOf("i", "em", "cite", "dfn", "var")
        val UNDERLINE = setOf("u", "ins")
        val STRIKE = setOf("s", "strike", "del")
        val VERTICAL = setOf("top", "middle", "bottom")
        val BREAKS = setOf("always", "page", "left", "right", "recto", "verso")
        val ALIGNMENTS =
            mapOf(
                "left" to "left",
                "start" to "left",
                "center" to "center",
                "right" to "right",
                "end" to "right",
                "justify" to "justify",
            )
        val SIZE_KEYWORDS =
            mapOf(
                "xx-small" to 0.6f,
                "x-small" to 0.75f,
                "small" to 0.89f,
                "medium" to 1f,
                "large" to 1.2f,
                "x-large" to 1.5f,
                "xx-large" to 2f,
                "xxx-large" to 3f,
            )
        val NUMBERS =
            mapOf(
                "decimal" to "1",
                "lower-alpha" to "a",
                "lower-latin" to "a",
                "upper-alpha" to "A",
                "upper-latin" to "A",
                "lower-roman" to "i",
                "upper-roman" to "I",
            )
        val LENGTH = Regex("""(-?\d*\.?\d+)(em|rem|ex|px|pt|%)?""")

        fun isBold(weight: String): Boolean? =
            when (weight) {
                "bold",
                "bolder" -> true
                "normal",
                "lighter" -> false
                else -> weight.toIntOrNull()?.let { it >= BOLD_WEIGHT }
            }

        /** [parse] of the value of the property [name], if it has one. */
        fun <T> Map<String, String>.read(name: String, parse: (String) -> T?): T? =
            this[name]?.let(parse)

        fun isItalic(style: String) = style == "italic" || style == "oblique"

        fun isSmallCaps(variant: String) = variant.split(' ').any { it == "small-caps" }

        /** Whether [lines] draw [line], or, if they say nothing, whether the tag does [byTag]. */
        fun drawn(lines: String?, line: String, byTag: Boolean) = lines?.contains(line) ?: byTag

        fun hasBorder(styles: String) = styles.split(' ').any { it != "none" && it != "hidden" }

        /**
         * A font size, [value], as a multiple of the size CSS starts from, in an element whose size
         * is [outer], on a page whose `html` has the size [rem].
         */
        fun scaleOf(value: String, outer: Float, rem: Float): Float? =
            SIZE_KEYWORDS[value]
                ?: when (value) {
                    "smaller" -> outer / STEP
                    "larger" -> outer * STEP
                    else ->
                        LENGTH.matchEntire(value)?.destructured?.let { (number, unit) ->
                            val n = number.toFloat()
                            when (unit) {
                                "em" -> outer * n
                                "%" -> outer * n / PERCENT
                                "ex" -> outer * n / PER_EX
                                "rem" -> rem * n
                                "px" -> n / PER_PX
                                "pt" -> n / PER_PT
                                else -> null
                            }
                        }
                }

        /** A length, [value], in ems; null for `auto` or what isn't a length. */
        fun emsOf(value: String): Float? =
            LENGTH.matchEntire(value)?.destructured?.let { (number, unit) ->
                val n = number.toFloat()
                when (unit) {
                    "em",
                    "rem" -> n
                    "ex" -> n / PER_EX
                    "px" -> n / PER_PX
                    "pt" -> n / PER_PT
                    "%" -> n / PERCENT_PER_EM
                    else -> if (n == 0f) 0f else null
                }
            }
    }
}
